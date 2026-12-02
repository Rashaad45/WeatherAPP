package com.example.weatherappproject;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

public class MainActivity extends AppCompatActivity {

    // OpenWeatherMap refreshes current conditions roughly every 10 minutes,
    // so polling faster than this only burns API quota.
    private static final long AUTO_REFRESH_INTERVAL_MS = 10 * DateUtils.MINUTE_IN_MILLIS;
    // How often the "Updated X min ago" label is re-rendered.
    private static final long LABEL_TICK_MS = DateUtils.MINUTE_IN_MILLIS;
    // Skip a fetch on resume if the data we have is newer than this.
    private static final long MIN_REFETCH_ON_RESUME_MS = 2 * DateUtils.MINUTE_IN_MILLIS;

    private static final String DEFAULT_CITY = "Mumbai";
    private static final String API_KEY = BuildConfig.OPENWEATHER_API_KEY;

    private TextView cityNameText, dateText, lastUpdatedText, temperatureText,
            humidityText, descriptionText, windText, feelsLikeText;
    private ImageView weatherIcon;
    private EditText cityNameInput;

    private final OkHttpClient httpClient = new OkHttpClient();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private String currentCity = DEFAULT_CITY;
    /** Observation time reported by the API (ms since epoch), 0 if none yet. */
    private long observedAtMs = 0;
    /** When this app last received data (ms since epoch), 0 if none yet. */
    private long fetchedAtMs = 0;

    private final Runnable autoRefresh = new Runnable() {
        @Override
        public void run() {
            fetchWeatherData(currentCity);
            handler.postDelayed(this, AUTO_REFRESH_INTERVAL_MS);
        }
    };

    private final Runnable labelTick = new Runnable() {
        @Override
        public void run() {
            updateLastUpdatedLabel();
            handler.postDelayed(this, LABEL_TICK_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        cityNameText = findViewById(R.id.cityNameText);
        dateText = findViewById(R.id.dateText);
        lastUpdatedText = findViewById(R.id.lastUpdatedText);
        temperatureText = findViewById(R.id.temperatureText);
        humidityText = findViewById(R.id.humidityText);
        windText = findViewById(R.id.windText);
        feelsLikeText = findViewById(R.id.feelsLikeText);
        descriptionText = findViewById(R.id.descriptionText);
        weatherIcon = findViewById(R.id.weatherIcon);
        cityNameInput = findViewById(R.id.cityNameInput);
        Button searchButton = findViewById(R.id.fetchWeatherButton);

        searchButton.setOnClickListener(view -> {
            String cityName = cityNameInput.getText().toString().trim();
            if (!cityName.isEmpty()) {
                fetchWeatherData(cityName);
            } else {
                cityNameInput.setError("Please enter a city name");
            }
        });

        if (API_KEY.isEmpty()) {
            Toast.makeText(this,
                    "Missing OPENWEATHER_API_KEY in local.properties",
                    Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        // Refresh right away if data is missing or stale, then keep refreshing
        // on a timer while the screen is visible.
        long age = System.currentTimeMillis() - fetchedAtMs;
        long firstDelay = (fetchedAtMs == 0 || age >= MIN_REFETCH_ON_RESUME_MS)
                ? 0
                : AUTO_REFRESH_INTERVAL_MS - Math.min(age, AUTO_REFRESH_INTERVAL_MS);
        handler.postDelayed(autoRefresh, firstDelay);
        handler.post(labelTick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        // Don't poll the API while the app is in the background.
        handler.removeCallbacks(autoRefresh);
        handler.removeCallbacks(labelTick);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private void fetchWeatherData(String cityName) {
        HttpUrl url = new HttpUrl.Builder()
                .scheme("https")
                .host("api.openweathermap.org")
                .addPathSegments("data/2.5/weather")
                .addQueryParameter("q", cityName) // properly URL-encoded
                .addQueryParameter("appid", API_KEY)
                .addQueryParameter("units", "metric")
                .build();

        executor.execute(() -> {
            Request request = new Request.Builder().url(url).build();
            try (Response response = httpClient.newCall(request).execute()) {
                ResponseBody body = response.body();
                if (response.isSuccessful() && body != null) {
                    String result = body.string();
                    runOnUiThread(() -> updateUI(result, cityName));
                } else {
                    final int statusCode = response.code();
                    runOnUiThread(() -> Toast.makeText(MainActivity.this,
                            "Error: " + statusCode + " - City not found or network issue",
                            Toast.LENGTH_LONG).show());
                }
            } catch (IOException e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this,
                        "Network error: " + e.getMessage(),
                        Toast.LENGTH_LONG).show());
            }
        });
    }

    private void updateUI(String result, String requestedCity) {
        try {
            JSONObject json = new JSONObject(result);
            JSONObject main = json.getJSONObject("main");
            double temperature = main.getDouble("temp");
            double feelsLike = main.getDouble("feels_like");
            double humidity = main.getDouble("humidity");
            // With units=metric, OpenWeatherMap returns wind speed in m/s.
            double windKmh = json.getJSONObject("wind").getDouble("speed") * 3.6;

            JSONObject weather = json.getJSONArray("weather").getJSONObject(0);
            String description = weather.getString("description");
            String iconCode = weather.getString("icon");

            int resId = getResources().getIdentifier("ic_" + iconCode, "drawable", getPackageName());
            weatherIcon.setImageResource(resId != 0 ? resId : R.drawable.ic_01d);

            cityNameText.setText(json.getString("name"));
            temperatureText.setText(String.format(Locale.getDefault(), "%.0f°", temperature));
            feelsLikeText.setText(String.format(Locale.getDefault(), "%.0f°", feelsLike));
            humidityText.setText(String.format(Locale.getDefault(), "%.0f%%", humidity));
            windText.setText(String.format(Locale.getDefault(), "%.0f km/h", windKmh));
            descriptionText.setText(capitalize(description));

            // Show the date in the searched city's own time zone.
            long nowMs = System.currentTimeMillis();
            int tzOffsetSeconds = json.optInt("timezone", 0);
            SimpleDateFormat fmt = new SimpleDateFormat("EEEE, MMM d", Locale.getDefault());
            fmt.setTimeZone(TimeZone.getTimeZone("GMT"));
            dateText.setText(fmt.format(new Date(nowMs + tzOffsetSeconds * 1000L)));

            // "dt" is when the weather station observation was taken (Unix seconds).
            observedAtMs = json.optLong("dt", nowMs / 1000) * 1000L;
            fetchedAtMs = nowMs;
            currentCity = requestedCity;
            updateLastUpdatedLabel();
        } catch (JSONException e) {
            Toast.makeText(this, "Error parsing weather data: " + e.getMessage(),
                    Toast.LENGTH_LONG).show();
        }
    }

    private void updateLastUpdatedLabel() {
        if (observedAtMs == 0) {
            lastUpdatedText.setText("");
            return;
        }
        long now = System.currentTimeMillis();
        // Guard against small clock differences making the time look "in the future".
        long observed = Math.min(observedAtMs, now);
        if (now - observed < DateUtils.MINUTE_IN_MILLIS) {
            lastUpdatedText.setText("Updated just now");
            return;
        }
        CharSequence ago = DateUtils.getRelativeTimeSpanString(
                observed, now, DateUtils.MINUTE_IN_MILLIS);
        lastUpdatedText.setText("Updated " + ago);
    }

    private static String capitalize(String s) {
        if (s == null || s.isEmpty()) return s;
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
