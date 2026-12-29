# Kaktarua WeatherBird (কাকতাড়ুয়া ওয়েদারবার্ড) — Android Weather & Forecasting Application

**Your Sky. Your Weather. Your Alert.**  
**আকাশের খবর, আপনার হাতেই।**  
*Powered by Kaktarua WeatherBird*

Kaktarua WeatherBird is a native Android weather forecasting, severe disaster alerting, agricultural advisory, and community observation application built exclusively in **Java + XML layouts** using **Material Design 3**, **MVVM + LiveData**, **Retrofit + OkHttp + Gson**, **Room**, **WorkManager**, **OSMDroid**, and **Firebase (Authentication, Cloud Firestore, Cloud Messaging)**.

---

## Architecture Overview

- **Language & UI**: 100% Java (`app/src/main/java/com/example/`) and XML layouts (`ViewBinding`, `Theme.Material3.DayNight.NoActionBar`, full Light & Dark mode, instant Bengali `bn` / English `en` switching).
- **MVVM & Repository Pattern**:
  - `MainWeatherViewModel` exposes `LiveData` streams for active weather, published WeatherBird meteorologist bulletins, combined official + automated severe alerts, verified community reports, saved locations, and RBAC user roles.
  - `WeatherRepository` coordinates the pluggable `WeatherProvider` (`OpenMeteoProvider`), offline Room cache (`KaktaruaDatabase`), and auth-gated `FirestoreRepository`.
- **Offline & Transparency Rules**:
  - Cached forecasts are persisted in Room (`weather_cache`) and always display an explicit offline/stale banner with the exact last-updated timestamp when live APIs are unreachable.
  - Automated numerical forecasts are clearly separated from **WeatherBird Meteorologist Forecasts** and **Override Active** bulletins.
  - Extended forecasts (Days 8–14) display explicit forecast uncertainty indicators.

---

## Weather, Radar & Map APIs (Free Tier — No Mandatory Paid Keys)

| Provider | Usage | Endpoint | API Key / Tier |
| :--- | :--- | :--- | :--- |
| **Open-Meteo Forecast** | Current conditions, 48h hourly, 14-day daily, UV, sunrise/sunset | `https://api.open-meteo.com/v1/forecast` | Free, no API key required |
| **Open-Meteo Air Quality** | US AQI, PM2.5, PM10, Ozone, NO₂ (CAMS) | `https://air-quality-api.open-meteo.com/v1/air-quality` | Free, no API key required |
| **Open-Meteo Geocoding** | Global city & town search (paired with offline 64-district Bangladesh directory) | `https://geocoding-api.open-meteo.com/v1/search` | Free, no API key required |
| **Open-Meteo Archive** | Historical weather archive (ERA5) for Forecast History & Weather Calendar | `https://archive-api.open-meteo.com/v1/archive` | Free, no API key required |
| **RainViewer** | Live precipitation radar overlay tiles | `https://api.rainviewer.com/public/weather-maps.json` | Free public radar tile API |
| **OpenStreetMap (OSMDroid)** | Native interactive map base layer (Rain, Clouds, Temp, Wind, Pressure) | Standard OSM Mapnik tiles | Free with OSM attribution |

To add an optional commercial secondary provider (e.g., OpenWeatherMap or WeatherAPI), implement `WeatherProvider.java` and supply your key via the **AI Studio Secrets panel** (injected via `BuildConfig`). Never hardcode API keys in source files.

---

## Firebase Setup & Backend Configuration

This project is pre-configured with Firebase Authentication (Google Sign-In via Jetpack Credential Manager) and Cloud Firestore (with zero-trust RBAC security rules in `firestore.rules` and schema in `firebase-blueprint.json`).

### Role-Based Access Control (RBAC)
- Regular signed-in users (`USER`) can sync saved locations, save agriculture profiles, read published bulletins/alerts, and submit/vote on WeatherBird community reports.
- `METEOROLOGIST`, `ADMIN`, and `SUPER_ADMIN` roles unlock the **WeatherBird Admin Panel** (Manual Forecast Editor, Forecast Preview/Management, Official Alert Issuance, Community Moderation, API Configuration, and Immutable Audit Log).
- Only `SUPER_ADMIN` can assign roles in `admin_roles`.

### Additional Firebase Console Steps for Full Production Push & Media Hosting
1. **Firebase Cloud Messaging (FCM)**:
   - `KaktaruaFirebaseMessagingService` is registered and handles incoming alert/bulletin push payloads on dedicated Android notification channels (`kaktarua_emergency_alerts`, `kaktarua_weather_warnings`, `kaktarua_meteorologist_bulletins`, `kaktarua_community_updates`) with quiet-hours support and emergency override.
   - To send server-triggered push broadcasts when an admin publishes an alert or forecast, enable **Firebase Cloud Messaging** in the Firebase Console and deploy a Cloud Function listening to `alerts/{alertId}` and `forecasts/{forecastId}` writes.
2. **Firebase Storage (Optional Cloud Photo Hosting for Community Reports)**:
   - `SubmitReportActivity` uses the zero-permission Android Photo Picker (`PickVisualMedia`). To share uploaded sky photos across devices, enable **Firebase Storage** in the Firebase Console and configure authenticated upload rules for `community_photos/{uid}/{filename}`.

---

## Building & Testing

- **Build Debug APK**: `gradle :app:assembleDebug`
- **Build Release Bundle (AAB)**: `gradle :app:bundleRelease` (configure upload keystore environment variables `KEYSTORE_PATH`, `STORE_PASSWORD`, `KEY_PASSWORD`)
- **Run Firestore Security Rules Tests**:
  ```bash
  FIRESTORE_EMULATOR_HOST="127.0.0.1:8085" node --test firestore.test.js
  ```
