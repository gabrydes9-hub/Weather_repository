Simple Java console weather app

This app asks the user for a city name, resolves coordinates using Open-Meteo's geocoding API, then fetches current weather from Open-Meteo and prints a user-friendly summary.

How to build & run:
- Requires Java 11+
- Build with Maven: mvn package
- Run: java -jar target/weather-app-1.0.jar

APIs used:
- https://geocoding-api.open-meteo.com/v1/search?name={city}
- https://api.open-meteo.com/v1/forecast?latitude={lat}&longitude={lon}&current_weather=true
