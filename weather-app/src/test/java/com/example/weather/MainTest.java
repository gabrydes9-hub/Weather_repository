package com.example.weather;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance.Lifecycle;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLConnection;
import java.net.URLStreamHandler;
import java.net.URLStreamHandlerFactory;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

@TestInstance(Lifecycle.PER_CLASS)
public class MainTest {

    // --- Mock HTTP infra ---
    static class MockResponse {
        final int status;
        final String body;
        MockResponse(int status, String body) { this.status = status; this.body = body; }
    }

    static class MockURLStreamHandlerFactory implements URLStreamHandlerFactory {
        @Override
        public URLStreamHandler createURLStreamHandler(String protocol) {
            if ("http".equalsIgnoreCase(protocol) || "https".equalsIgnoreCase(protocol)) {
                return new URLStreamHandler() {
                    @Override
                    protected URLConnection openConnection(URL u) {
                        return new MockHttpURLConnection(u);
                    }
                };
            }
            return null;
        }
    }

    static class MockHttpURLConnection extends HttpURLConnection {
        MockHttpURLConnection(URL u) { super(u); }

        @Override public void disconnect() {}
        @Override public boolean usingProxy() { return false; }
        @Override public void connect() {}

        @Override
        public InputStream getInputStream() {
            MockResponse r = MockHttpServer.getResponseForHost(url.getHost());
            if (r == null) return new ByteArrayInputStream(new byte[0]);
            if (r.status >= 200 && r.status < 300) {
                return new ByteArrayInputStream(r.body.getBytes(StandardCharsets.UTF_8));
            }
            return new ByteArrayInputStream(new byte[0]);
        }

        @Override
        public InputStream getErrorStream() {
            MockResponse r = MockHttpServer.getResponseForHost(url.getHost());
            if (r == null) return null;
            if (!(r.status >= 200 && r.status < 300)) {
                return new ByteArrayInputStream(r.body.getBytes(StandardCharsets.UTF_8));
            }
            return null;
        }

        @Override
        public int getResponseCode() {
            MockResponse r = MockHttpServer.getResponseForHost(url.getHost());
            return r == null ? 404 : r.status;
        }
    }

    static class MockHttpServer {
        private static final Map<String, MockResponse> RESP = new ConcurrentHashMap<>();

        static void setResponse(String host, int status, String body) {
            RESP.put(host, new MockResponse(status, body));
        }

        static void clear() { RESP.clear(); }

        static MockResponse getResponseForHost(String host) {
            return RESP.get(host);
        }
    }

    private static boolean factoryRegistered = false;

    @BeforeAll
    void registerFactory() {
        if (!factoryRegistered) {
            try {
                URL.setURLStreamHandlerFactory(new MockURLStreamHandlerFactory());
            } catch (Error | Exception e) {
                // setURLStreamHandlerFactory può essere chiamato una sola volta per JVM:
                // se fallisce perché già registrato, ignoriamo e proseguiamo.
            }
            factoryRegistered = true;
        }
    }

    @AfterEach
    void clearMockResponses() {
        MockHttpServer.clear();
    }

    // Reflection helper
    private Method getPrivateMethod(String name, Class<?>... params) throws NoSuchMethodException {
        Method m = Main.class.getDeclaredMethod(name, params);
        m.setAccessible(true);
        return m;
    }

    // mapWeatherCode tests
    @Test
    void testMapWeatherCode_knownCodes() throws Exception {
        Method map = getPrivateMethod("mapWeatherCode", int.class);

        assertEquals("Cielo sereno", map.invoke(null, 0));
        assertEquals("Parzialmente nuvoloso / Variabile", map.invoke(null, 1));
        assertEquals("Parzialmente nuvoloso / Variabile", map.invoke(null, 2));
        assertEquals("Parzialmente nuvoloso / Variabile", map.invoke(null, 3));
        assertEquals("Nebbia", map.invoke(null, 45));
        assertEquals("Pioggia leggera", map.invoke(null, 51));
        assertEquals("Pioggia", map.invoke(null, 61));
        assertEquals("Neve", map.invoke(null, 71));
        assertEquals("Rovesci", map.invoke(null, 80));
        assertEquals("Temporale", map.invoke(null, 95));

        Object res = map.invoke(null, 12345);
        assertTrue(res instanceof String);
        assertTrue(((String) res).contains("Non disponibile (codice: 12345)"));
    }



    // httpGet tests
    @Test
    void testHttpGet_successAndError() throws Exception {
        Method httpGet = getPrivateMethod("httpGet", String.class);

        String host = "geocoding-api.open-meteo.com";
        String body = "{\"results\":[{\"latitude\":1.0,\"longitude\":2.0}]}";
        MockHttpServer.setResponse(host, 200, body);

        String url = "https://" + host + "/v1/search?name=Rome&count=1";
        String resp = (String) httpGet.invoke(null, url);
        assertNotNull(resp);
        assertTrue(resp.contains("\"results\""));

        String host2 = "api.open-meteo.com";
        MockHttpServer.setResponse(host2, 500, "Internal server error");

        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(err, true, "UTF-8"));

        String url2 = "https://" + host2 + "/v1/forecast?latitude=1&longitude=2";
        Object resp2 = httpGet.invoke(null, url2);
        assertNull(resp2);
        System.err.flush();
        System.setErr(originalErr);
        String stderr = err.toString("UTF-8");
        assertTrue(stderr.contains("HTTP error 500") || stderr.contains("500"));
    }

    // geocodeCity tests
    @Test
    void testGeocodeCity_success() throws Exception {
        Method geocode = getPrivateMethod("geocodeCity", String.class);

        String host = "geocoding-api.open-meteo.com";
        String body = "{\"results\":[{\"latitude\":41.89,\"longitude\":12.49}]}";
        MockHttpServer.setResponse(host, 200, body);

        double[] coords = (double[]) geocode.invoke(null, "Roma");
        assertNotNull(coords);
        assertEquals(41.89, coords[0], 1e-9);
        assertEquals(12.49, coords[1], 1e-9);
    }

    @Test
    void testGeocodeCity_missingResultsField() throws Exception {
        Method geocode = getPrivateMethod("geocodeCity", String.class);

        String host = "geocoding-api.open-meteo.com";
        MockHttpServer.setResponse(host, 200, "{\"no_results\":[]}");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(err, true, "UTF-8"));

        Object res = geocode.invoke(null, "X");
        assertNull(res);

        System.err.flush();
        System.setErr(originalErr);
        String stderr = err.toString("UTF-8");
        assertTrue(stderr.contains("missing 'results'") || stderr.length() > 0);
    }

    @Test
    void testGeocodeCity_emptyResults() throws Exception {
        Method geocode = getPrivateMethod("geocodeCity", String.class);

        String host = "geocoding-api.open-meteo.com";
        MockHttpServer.setResponse(host, 200, "{\"results\":[]}");
        Object res = geocode.invoke(null, "Y");
        assertNull(res);
    }

    @Test
    void testGeocodeCity_missingLatLon() throws Exception {
        Method geocode = getPrivateMethod("geocodeCity", String.class);

        String host = "geocoding-api.open-meteo.com";
        MockHttpServer.setResponse(host, 200, "{\"results\":[{}]}");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(err, true, "UTF-8"));

        Object res = geocode.invoke(null, "Z");
        assertNull(res);

        System.err.flush();
        System.setErr(originalErr);
        String stderr = err.toString("UTF-8");
        assertTrue(stderr.contains("missing latitude/longitude") || stderr.length() > 0);
    }

    @Test
    void testGeocodeCity_parsingErrorAndOutOfRange() throws Exception {
        Method geocode = getPrivateMethod("geocodeCity", String.class);
        String host = "geocoding-api.open-meteo.com";

        MockHttpServer.setResponse(host, 200, "{\"results\":[{\"latitude\":\"notanumber\",\"longitude\":\"x\"}]}");
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        PrintStream originalErr = System.err;
        System.setErr(new PrintStream(err, true, "UTF-8"));
        Object res1 = geocode.invoke(null, "P1");
        assertNull(res1);
        System.err.flush();
        System.setErr(originalErr);

        MockHttpServer.setResponse(host, 200, "{\"results\":[{\"latitude\":200.0,\"longitude\":0.0}]}");
        ByteArrayOutputStream err2 = new ByteArrayOutputStream();
        System.setErr(new PrintStream(err2, true, "UTF-8"));
        Object res2 = geocode.invoke(null, "P2");
        assertNull(res2);
        System.err.flush();
        System.setErr(originalErr);
    }

    // fetchCurrentWeather tests
    @Test
    void testFetchCurrentWeather_successAndMissing() throws Exception {
        Method fetch = getPrivateMethod("fetchCurrentWeather", double.class, double.class);

        String host = "api.open-meteo.com";
        String body = "{\"current_weather\":{\"temperature\":20.5,\"windspeed\":3.2,\"winddirection\":270,\"weathercode\":61,\"time\":\"2023-01-01T00:00:00Z\"}}";
        MockHttpServer.setResponse(host, 200, body);

        Object weatherObj = fetch.invoke(null, 1.0d, 2.0d);
        assertNotNull(weatherObj);
        assertTrue(weatherObj instanceof com.google.gson.JsonObject);
        com.google.gson.JsonObject json = (com.google.gson.JsonObject) weatherObj;
        assertEquals(20.5, json.get("temperature").getAsDouble(), 1e-9);

        MockHttpServer.setResponse(host, 200, "{}");
        Object missing = fetch.invoke(null, 1.0d, 2.0d);
        assertNull(missing);
    }
}