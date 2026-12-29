package com.opentripper;

import android.os.Handler;
import android.os.Looper;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * Fetches daily keyless city-wise Indian petrol prices from https://fuelrate.in/data/city_stats.json
 * with 24-hour caching in SharedPreferences and offline fallback.
 */
public final class FuelPriceHelper {

    public static final String FUELRATE_URL = "https://fuelrate.in/data/city_stats.json";
    public static final long CACHE_TTL_MS = 24L * 60L * 60L * 1000L;
    public static final float MISMATCH_EPSILON = 0.10f;

    public static class PriceResult {
        public final String cityKey;
        public final String cityName;
        public final float petrolPrice;
        public final String asOf;

        public PriceResult(String cityKey, String cityName, float petrolPrice, String asOf) {
            this.cityKey = cityKey;
            this.cityName = cityName;
            this.petrolPrice = petrolPrice;
            this.asOf = asOf;
        }
    }

    public static class CityItem {
        public final String key;
        public final String label;
        public final float petrolPrice;
        public final String asOf;

        public CityItem(String key, String label, float petrolPrice, String asOf) {
            this.key = key;
            this.label = label;
            this.petrolPrice = petrolPrice;
            this.asOf = asOf;
        }
    }

    public interface Callback {
        void onPriceFetched(PriceResult result);
        void onError(String message);
    }

    public interface CitiesCallback {
        void onCitiesLoaded(List<CityItem> cities);
        void onError(String message);
    }

    private FuelPriceHelper() {}

    public static boolean isPriceMismatch(float savedPrice, float livePrice) {
        return savedPrice > 0f && livePrice > 0f && Math.abs(livePrice - savedPrice) >= MISMATCH_EPSILON;
    }

    public static float computeLiters(float amountInr, float pricePerLiter) {
        if (amountInr <= 0f || pricePerLiter <= 0f) return 0f;
        return amountInr / pricePerLiter;
    }

    public static PriceResult parseCityPrice(String jsonText, String cityKey) {
        if (jsonText == null || jsonText.isEmpty() || cityKey == null) return null;
        try {
            JSONObject root = new JSONObject(jsonText);
            String globalAsOf = root.optString("as_of", "");
            JSONObject cities = root.optJSONObject("cities");
            if (cities == null) return null;
            String normalized = cityKey.trim().toLowerCase(Locale.US);
            JSONObject cityObj = cities.optJSONObject(normalized);
            if (cityObj == null) {
                // Fallback: match display name case-insensitively
                Iterator<String> it = cities.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject cand = cities.optJSONObject(k);
                    if (cand != null && normalized.equals(cand.optString("name", "").trim().toLowerCase(Locale.US))) {
                        normalized = k;
                        cityObj = cand;
                        break;
                    }
                }
            }
            if (cityObj == null) return null;
            JSONObject fuels = cityObj.optJSONObject("fuels");
            JSONObject petrol = fuels != null ? fuels.optJSONObject("petrol") : null;
            if (petrol == null) return null;
            double price = petrol.optDouble("price", -1.0);
            if (price <= 0.0) return null;
            String asOf = petrol.optString("as_of", globalAsOf);
            String name = cityObj.optString("name", cityKey);
            return new PriceResult(normalized, name, (float) price, asOf);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static List<CityItem> parseAllCities(String jsonText) {
        List<CityItem> list = new ArrayList<>();
        if (jsonText == null || jsonText.isEmpty()) return list;
        try {
            JSONObject root = new JSONObject(jsonText);
            String globalAsOf = root.optString("as_of", "");
            JSONObject cities = root.optJSONObject("cities");
            if (cities == null) return list;
            Iterator<String> it = cities.keys();
            while (it.hasNext()) {
                String key = it.next();
                JSONObject c = cities.optJSONObject(key);
                if (c == null) continue;
                JSONObject fuels = c.optJSONObject("fuels");
                JSONObject petrol = fuels != null ? fuels.optJSONObject("petrol") : null;
                if (petrol == null) continue;
                double price = petrol.optDouble("price", -1.0);
                if (price <= 0.0) continue;
                String name = c.optString("name", key);
                String state = c.optString("state", "");
                String asOf = petrol.optString("as_of", globalAsOf);
                String label = state.isEmpty() ? name : (name + ", " + state);
                list.add(new CityItem(key, label, (float) price, asOf));
            }
            Collections.sort(list, (a, b) -> a.label.compareToIgnoreCase(b.label));
        } catch (Throwable ignored) {}
        return list;
    }

    public static void fetchLivePrice(TripperPrefs prefs, String cityKey, boolean forceRefresh, Callback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        String cached = prefs.getCachedPricesJson();
        long ageMs = System.currentTimeMillis() - prefs.getCachedPricesTs();
        if (!forceRefresh && !cached.isEmpty() && ageMs < CACHE_TTL_MS) {
            PriceResult res = parseCityPrice(cached, cityKey);
            if (res != null) {
                main.post(() -> callback.onPriceFetched(res));
                return;
            }
        }

        new Thread(() -> {
            try {
                String json = downloadJson(FUELRATE_URL);
                prefs.setCachedPricesJson(json, System.currentTimeMillis());
                PriceResult res = parseCityPrice(json, cityKey);
                if (res != null) {
                    main.post(() -> callback.onPriceFetched(res));
                } else {
                    main.post(() -> callback.onError("City '" + cityKey + "' not found in live feed."));
                }
            } catch (Throwable t) {
                // Fallback to stale cache if offline
                PriceResult fallback = parseCityPrice(cached, cityKey);
                if (fallback != null) {
                    main.post(() -> callback.onPriceFetched(fallback));
                } else {
                    main.post(() -> callback.onError("Offline / could not fetch live price."));
                }
            }
        }).start();
    }

    public static void fetchAllCities(TripperPrefs prefs, boolean forceRefresh, CitiesCallback callback) {
        Handler main = new Handler(Looper.getMainLooper());
        String cached = prefs.getCachedPricesJson();
        long ageMs = System.currentTimeMillis() - prefs.getCachedPricesTs();
        if (!forceRefresh && !cached.isEmpty() && ageMs < CACHE_TTL_MS) {
            List<CityItem> items = parseAllCities(cached);
            if (!items.isEmpty()) {
                main.post(() -> callback.onCitiesLoaded(items));
                return;
            }
        }

        new Thread(() -> {
            try {
                String json = downloadJson(FUELRATE_URL);
                prefs.setCachedPricesJson(json, System.currentTimeMillis());
                List<CityItem> items = parseAllCities(json);
                if (!items.isEmpty()) {
                    main.post(() -> callback.onCitiesLoaded(items));
                } else {
                    main.post(() -> callback.onError("Live city list empty."));
                }
            } catch (Throwable t) {
                List<CityItem> fallback = parseAllCities(cached);
                if (!fallback.isEmpty()) {
                    main.post(() -> callback.onCitiesLoaded(fallback));
                } else {
                    main.post(() -> callback.onError("Offline / could not load city list."));
                }
            }
        }).start();
    }

    private static String downloadJson(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("User-Agent", "OpenTripper-Android/0.8");
            int code = conn.getResponseCode();
            if (code != 200) throw new IllegalStateException("HTTP " + code);
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) sb.append(line);
            }
            return sb.toString();
        } finally {
            if (conn != null) conn.disconnect();
        }
    }
}
