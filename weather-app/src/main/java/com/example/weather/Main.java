package com.example.weather;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URLEncoder;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;

public class Main {
    private static final Gson gson = new Gson();

    // Cache in memoria: cityKey -> dati meteo + coordinate + timestamp
    private static final Map<String, CachedWeather> CACHE = new HashMap<>();
    // TTL cache: 1 ora
    private static final long CACHE_TTL_MILLIS = 60L * 60L * 1000L;

    private static class CachedWeather {
        final double[] coords;
        final JsonObject weather;
        final long timestampMillis;

        CachedWeather(double[] coords, JsonObject weather, long timestampMillis) {
            this.coords = coords;
            this.weather = weather;
            this.timestampMillis = timestampMillis;
        }
    }

public static void main(String[] args) throws Exception {
    Scanner scanner = new Scanner(System.in, "UTF-8");

    while (true) {
        System.out.print("Inserisci il nome della città (o più città separate da virgola, 'esc' per uscire): ");
        String input = scanner.nextLine().trim();

        if (input.equalsIgnoreCase("esc")) {
            System.out.println("Uscita richiesta dall'utente.");
            break;
        }

        if (input.isEmpty()) {
            System.out.println("Nessuna città inserita. Riprova.");
            continue;
        }

        // Supporto per più città: separate da virgola
        String[] cities = input.split(",");
        for (String rawCity : cities) {
            String city = rawCity.trim();
            if (city.isEmpty()) {
                continue;
            }
            try {
                processCity(city);
            } catch (IOException e) {
                System.err.println("Errore nel recupero dati per " + city + ": " + e.getMessage());
            }
        }

        System.out.println(); // riga vuota tra un giro e l'altro
    }
}

    private static void processCity(String city) throws IOException {
        String cityKey = normalizeCityKey(city);

        long now = System.currentTimeMillis();

        // 1. Verifica cache
        CachedWeather cached = CACHE.get(cityKey);
        if (cached != null && (now - cached.timestampMillis) < CACHE_TTL_MILLIS) {
            System.out.println("\n[Dalla cache] Dati meteo per: " + city);
            printWeather(city, cached.coords, cached.weather);
            return;
        }

        // 2. Geocoding
        double[] coords = geocodeCity(city);
        if (coords == null) {
            System.out.println("Non ho trovato la città: " + city);
            return;
        }
        System.out.printf(Locale.US, "Coordinate risolte per %s: %.6f, %.6f%n", city, coords[0], coords[1]);

        // 3. Meteo corrente
        JsonObject weather = fetchCurrentWeather(coords[0], coords[1]);
        if (weather == null) {
            System.out.println("Impossibile recuperare i dati meteo per " + city + ".");
            return;
        }

        // 4. Salva in cache
        CACHE.put(cityKey, new CachedWeather(coords, weather, now));

        // 5. Stampa
        printWeather(city, coords, weather);
    }

    private static String normalizeCityKey(String city) {
        return city.trim().toLowerCase(Locale.ROOT);
    }

    private static double[] geocodeCity(String city) throws IOException {
        String q = URLEncoder.encode(city, "UTF-8");
        String url = "https://geocoding-api.open-meteo.com/v1/search?name=" + q + "&count=1";
        String resp = httpGet(url);
        if (resp == null) return null;
        JsonObject obj = gson.fromJson(resp, JsonObject.class);
        if (!obj.has("results")) {
            System.err.println("Geocoding API response missing 'results' field: " + resp);
            return null;
        }
        JsonArray results = obj.getAsJsonArray("results");
        if (results.size() == 0) {
            System.err.println("Geocoding API returned empty results: " + resp);
            return null;
        }
        JsonObject first = results.get(0).getAsJsonObject();
        if (!first.has("latitude") || !first.has("longitude")) {
            System.err.println("Geocoding result missing latitude/longitude: " + first.toString());
            System.err.println("Full response: " + resp);
            return null;
        }
        double lat;
        double lon;
        try {
            lat = first.get("latitude").getAsDouble();
            lon = first.get("longitude").getAsDouble();
        } catch (Exception e) {
            System.err.println("Unable to parse latitude/longitude: " + e.getMessage());
            System.err.println("Geocoding result: " + first.toString());
            return null;
        }
        if (lat < -90 || lat > 90 || lon < -180 || lon > 180) {
            System.err.println("Geocoding returned out-of-range coordinates: lat=" + lat + ", lon=" + lon);
            System.err.println("Full response: " + resp);
            return null;
        }
        return new double[]{lat, lon};
    }

    private static JsonObject fetchCurrentWeather(double lat, double lon) throws IOException {
        String url = String.format(Locale.US,
                "https://api.open-meteo.com/v1/forecast?latitude=%f&longitude=%f&current_weather=true&temperature_unit=celsius",
                lat, lon);
        String resp = httpGet(url);
        if (resp == null) return null;
        JsonObject obj = gson.fromJson(resp, JsonObject.class);
        if (!obj.has("current_weather")) return null;
        return obj.getAsJsonObject("current_weather");
    }

    private static String httpGet(String urlStr) throws IOException {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        int status = conn.getResponseCode();
        BufferedReader in = new BufferedReader(new InputStreamReader(
                status >= 200 && status < 300 ? conn.getInputStream() : conn.getErrorStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = in.readLine()) != null) sb.append(line).append('\n');
        in.close();
        if (status < 200 || status >= 300) {
            System.err.println("HTTP error " + status + ": " + sb.toString());
            return null;
        }
        return sb.toString();
    }

    private static void printWeather(String city, double[] coords, JsonObject weather) {
        double temp = weather.has("temperature") ? weather.get("temperature").getAsDouble() : Double.NaN;
        double wind = weather.has("windspeed") ? weather.get("windspeed").getAsDouble() : Double.NaN;
        int windDir = weather.has("winddirection") ? weather.get("winddirection").getAsInt() : -1;
        int weatherCode = weather.has("weathercode") ? weather.get("weathercode").getAsInt() : -1;
        String time = weather.has("time") ? weather.get("time").getAsString() : "";

        System.out.println("\n--- Meteo per: " + city + " ---");
        System.out.printf("Coordinate: %.4f, %.4f%n", coords[0], coords[1]);
        System.out.println("Ora osservazione: " + time);
        System.out.printf("Temperatura: %.1f °C%n", temp);
        System.out.printf("Velocità del vento: %.1f m/s%n", wind);
        System.out.println("Direzione del vento: " + windDir + "°\n");
        System.out.println("Condizioni: " + mapWeatherCode(weatherCode));
    }

    private static String mapWeatherCode(int code) {
        // Map semplificato basato sulla documentazione Open-Meteo
        switch (code) {
            case 0: return "Cielo sereno";
            case 1: case 2: case 3: return "Parzialmente nuvoloso / Variabile";
            case 45: case 48: return "Nebbia";
            case 51: case 53: case 55: return "Pioggia leggera";
            case 61: case 63: case 65: return "Pioggia";
            case 71: case 73: case 75: return "Neve";
            case 80: case 81: case 82: return "Rovesci";
            case 95: case 96: case 99: return "Temporale";
            default: return "Non disponibile (codice: " + code + ")";
        }
    }
}