package id.rijal.p6_apk_islami;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.media.MediaPlayer;
import android.os.Bundle;
import android.os.CountDownTimer;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity implements LocationListener {

    // UI Components
    private TextView tvLocation, tvDate, tvRealTimeClock, tvNextPrayerName, tvCountdown;
    private View rowSubuh, rowDzuhur, rowAshar, rowMaghrib, rowIsya;

    // API CONFIG MYQURAN V2
    private static final String BASE_URL_SEARCH = "https://api.myquran.com/v2/sholat/kota/cari/";
    private static final String BASE_URL_SCHEDULE = "https://api.myquran.com/v2/sholat/jadwal/";

    private String currentCity = "Jakarta"; // Default

    // Timer & Audio
    private CountDownTimer countDownTimer;
    private MediaPlayer mediaPlayer;
    private Handler realTimeHandler;
    private Runnable realTimeRunnable;

    // GPS
    private LocationManager locationManager;
    private static final int PERMISSION_CODE = 100;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        initializeViews();
        startRealTimeClock();
        checkPermissionAndGetLocation();
    }

    private void initializeViews() {
        tvRealTimeClock = findViewById(R.id.tvRealTimeClock);
        tvLocation = findViewById(R.id.tvLocation);
        tvDate = findViewById(R.id.tvDate);
        tvNextPrayerName = findViewById(R.id.tvNextPrayerName);
        tvCountdown = findViewById(R.id.tvCountdown);

        rowSubuh = findViewById(R.id.rowSubuh);
        rowDzuhur = findViewById(R.id.rowDzuhur);
        rowAshar = findViewById(R.id.rowAshar);
        rowMaghrib = findViewById(R.id.rowMaghrib);
        rowIsya = findViewById(R.id.rowIsya);

        setPrayerLabel(rowSubuh, "Subuh");
        setPrayerLabel(rowDzuhur, "Dzuhur");
        setPrayerLabel(rowAshar, "Ashar");
        setPrayerLabel(rowMaghrib, "Maghrib");
        setPrayerLabel(rowIsya, "Isya");
    }

    // --- JAM REALTIME (JAM BESAR) ---
    private void startRealTimeClock() {
        realTimeHandler = new Handler(Looper.getMainLooper());
        realTimeRunnable = new Runnable() {
            @Override
            public void run() {
                Date now = new Date();
                // Jam Format: 14:30:05
                SimpleDateFormat sdfTime = new SimpleDateFormat("HH:mm:ss", Locale.getDefault());
                tvRealTimeClock.setText(sdfTime.format(now));

                // Tanggal Format: Senin, 01 Jan 2025
                SimpleDateFormat sdfDate = new SimpleDateFormat("EEEE, dd MMMM yyyy", new Locale("id", "ID"));
                tvDate.setText(sdfDate.format(now));

                realTimeHandler.postDelayed(this, 1000);
            }
        };
        realTimeHandler.post(realTimeRunnable);
    }

    // --- LOGIKA LOKASI GPS ---
    private void checkPermissionAndGetLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, PERMISSION_CODE);
        } else {
            getLocation();
        }
    }

    private void getLocation() {
        try {
            locationManager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
            boolean isNet = locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER);
            boolean isGps = locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER);

            if (!isNet && !isGps) {
                Toast.makeText(this, "GPS Mati. Menggunakan Jakarta.", Toast.LENGTH_SHORT).show();
                fetchCityIdFromApi("jakarta");
                return;
            }

            if (isNet) {
                locationManager.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000, 10, this);
            } else if (isGps) {
                locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 5000, 10, this);
            }
        } catch (SecurityException e) { e.printStackTrace(); }
    }

    @Override
    public void onLocationChanged(@NonNull Location location) {
        locationManager.removeUpdates(this); // Stop update agar hemat baterai
        Geocoder geocoder = new Geocoder(this, Locale.getDefault());
        try {
            List<Address> addresses = geocoder.getFromLocation(location.getLatitude(), location.getLongitude(), 1);
            if (addresses != null && !addresses.isEmpty()) {
                String city = addresses.get(0).getSubAdminArea(); // "Kota Bandung"
                if (city == null) city = addresses.get(0).getLocality();

                if (city != null) {
                    // Bersihkan nama kota agar pencarian API lebih akurat
                    // MyQuran API suka nama kota tanpa "Kota/Kabupaten" di depannya untuk hasil terbaik
                    String cleanCity = city.toLowerCase()
                            .replace("kota ", "")
                            .replace("kabupaten ", "")
                            .replace("adm. ", "")
                            .trim();

                    currentCity = cleanCity;
                    tvLocation.setText("Lokasi: " + capitalize(cleanCity));
                    fetchCityIdFromApi(cleanCity);
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            fetchCityIdFromApi("jakarta");
        }
    }

    // --- LOGIKA API MYQURAN (2 LANGKAH) ---

    // Langkah 1: Cari ID Kota berdasarkan nama
    private void fetchCityIdFromApi(String cityName) {
        tvNextPrayerName.setText("Mencari Kota...");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Handler handler = new Handler(Looper.getMainLooper());

        executor.execute(() -> {
            String cityId = null;
            try {
                // Endpoint: https://api.myquran.com/v2/sholat/kota/cari/{nama}
                String urlStr = BASE_URL_SEARCH + cityName;
                String response = httpGet(urlStr);

                JSONObject root = new JSONObject(response);
                if (root.getBoolean("status")) {
                    JSONArray data = root.getJSONArray("data");
                    if (data.length() > 0) {
                        // Ambil hasil pertama
                        JSONObject cityObj = data.getJSONObject(0);
                        cityId = cityObj.getString("id");
                    }
                }
            } catch (Exception e) { e.printStackTrace(); }

            String finalCityId = cityId;
            handler.post(() -> {
                if (finalCityId != null) {
                    fetchScheduleFromApi(finalCityId);
                } else {
                    tvNextPrayerName.setText("Kota tidak ditemukan");
                    // Fallback ke Jakarta ID 1301 jika gagal
                    fetchScheduleFromApi("1301");
                }
            });
        });
    }

    // Langkah 2: Ambil Jadwal berdasarkan ID Kota
    private void fetchScheduleFromApi(String cityId) {
        tvNextPrayerName.setText("Memuat Jadwal...");
        ExecutorService executor = Executors.newSingleThreadExecutor();
        Handler handler = new Handler(Looper.getMainLooper());

        executor.execute(() -> {
            String result = null;
            try {
                // Format tanggal hari ini yyyy/MM/dd
                SimpleDateFormat sdf = new SimpleDateFormat("yyyy/MM/dd", Locale.getDefault());
                String datePath = sdf.format(new Date());

                // Endpoint: https://api.myquran.com/v2/sholat/jadwal/{id}/{yyyy}/{mm}/{dd}
                String urlStr = BASE_URL_SCHEDULE + cityId + "/" + datePath;
                result = httpGet(urlStr);
            } catch (Exception e) { e.printStackTrace(); }

            String finalResult = result;
            handler.post(() -> {
                if (finalResult != null) {
                    parseSchedule(finalResult);
                } else {
                    tvNextPrayerName.setText("Gagal Koneksi");
                }
            });
        });
    }

    // Helper HTTP Request
    private String httpGet(String urlStr) throws Exception {
        URL url = new URL(urlStr);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);

        if (conn.getResponseCode() == 200) {
            BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream()));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = in.readLine()) != null) sb.append(line);
            in.close();
            return sb.toString();
        }
        return null;
    }

    private void parseSchedule(String json) {
        try {
            JSONObject root = new JSONObject(json);
            if (!root.getBoolean("status")) return;

            JSONObject data = root.getJSONObject("data");
            JSONObject jadwal = data.getJSONObject("jadwal");

            String subuh = jadwal.getString("subuh");
            String dzuhur = jadwal.getString("dzuhur");
            String ashar = jadwal.getString("ashar");
            String maghrib = jadwal.getString("maghrib");
            String isya = jadwal.getString("isya");

            setPrayerTime(rowSubuh, subuh);
            setPrayerTime(rowDzuhur, dzuhur);
            setPrayerTime(rowAshar, ashar);
            setPrayerTime(rowMaghrib, maghrib);
            setPrayerTime(rowIsya, isya);

            setupCountdown(subuh, dzuhur, ashar, maghrib, isya);

        } catch (Exception e) { e.printStackTrace(); }
    }

    // --- LOGIKA COUNTDOWN & UI ---

    private void setupCountdown(String subuh, String dzuhur, String ashar, String maghrib, String isya) {
        try {
            SimpleDateFormat sdf = new SimpleDateFormat("HH:mm", Locale.getDefault());
            Date now = new Date();
            String nowStr = sdf.format(now);
            Date currentDate = sdf.parse(nowStr);

            String[] names = {"Subuh", "Dzuhur", "Ashar", "Maghrib", "Isya"};
            String[] times = {subuh, dzuhur, ashar, maghrib, isya};

            Date nextTime = null;
            String nextName = "";
            int nextIndex = -1;

            for (int i = 0; i < times.length; i++) {
                Date t = sdf.parse(times[i]);
                if (t.after(currentDate)) {
                    nextTime = t;
                    nextName = names[i];
                    nextIndex = i;
                    break;
                }
            }

            if (nextTime == null) {
                nextName = "Subuh (Besok)";
                nextTime = sdf.parse(subuh);
                nextIndex = 0;
            }

            highlightPrayer(nextIndex);
            tvNextPrayerName.setText("Menuju " + nextName);

            // Hitung selisih millis
            Calendar cTarget = Calendar.getInstance();
            Calendar cTemp = Calendar.getInstance();
            cTemp.setTime(nextTime);
            cTarget.set(Calendar.HOUR_OF_DAY, cTemp.get(Calendar.HOUR_OF_DAY));
            cTarget.set(Calendar.MINUTE, cTemp.get(Calendar.MINUTE));
            cTarget.set(Calendar.SECOND, 0);

            if (cTarget.getTimeInMillis() < System.currentTimeMillis()) {
                cTarget.add(Calendar.DAY_OF_YEAR, 1);
            }

            long diff = cTarget.getTimeInMillis() - System.currentTimeMillis();
            startTimer(diff);

        } catch (Exception e) { e.printStackTrace(); }
    }

    private void startTimer(long millis) {
        if (countDownTimer != null) countDownTimer.cancel();
        countDownTimer = new CountDownTimer(millis, 1000) {
            public void onTick(long l) {
                long sec = l / 1000;
                long min = sec / 60;
                long hr = min / 60;
                tvCountdown.setText(String.format(Locale.getDefault(), "%02d : %02d : %02d", hr, min % 60, sec % 60));
            }
            public void onFinish() {
                tvCountdown.setText("00 : 00 : 00");
                tvNextPrayerName.setText("WAKTU SHOLAT!");
                playAdzan();
            }
        }.start();
    }

    private void playAdzan() {
        try {
            if (mediaPlayer != null) mediaPlayer.release();
            mediaPlayer = MediaPlayer.create(this, R.raw.adzan);
            if (mediaPlayer != null) {
                mediaPlayer.start();
                mediaPlayer.setOnCompletionListener(mp -> { mp.release(); mediaPlayer = null; });
            }
        } catch (Exception e) { e.printStackTrace(); }
    }

    private void highlightPrayer(int idx) {
        resetRow(rowSubuh); resetRow(rowDzuhur); resetRow(rowAshar);
        resetRow(rowMaghrib); resetRow(rowIsya);

        View target = null;
        if (idx==0) target=rowSubuh; else if (idx==1) target=rowDzuhur;
        else if (idx==2) target=rowAshar; else if (idx==3) target=rowMaghrib;
        else if (idx==4) target=rowIsya;

        if (target != null) {
            TextView tv = target.findViewById(R.id.tvPrayerTime);
            tv.setTextColor(getResources().getColor(android.R.color.holo_red_dark));
        }
    }

    private void resetRow(View v) {
        TextView tv = v.findViewById(R.id.tvPrayerTime);
        tv.setTextColor(0xFF00796B);
    }

    private void setPrayerLabel(View v, String s) { ((TextView)v.findViewById(R.id.tvPrayerName)).setText(s); }
    private void setPrayerTime(View v, String s) { ((TextView)v.findViewById(R.id.tvPrayerTime)).setText(s); }
    private String capitalize(String s) { return (s == null || s.isEmpty()) ? s : s.substring(0, 1).toUpperCase() + s.substring(1); }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (countDownTimer!=null) countDownTimer.cancel();
        if (mediaPlayer!=null) mediaPlayer.release();
        if (realTimeHandler!=null) realTimeHandler.removeCallbacks(realTimeRunnable);
    }

    @Override public void onStatusChanged(String p, int s, Bundle e) {}
    @Override public void onProviderEnabled(@NonNull String p) {}
    @Override public void onProviderDisabled(@NonNull String p) {}
    @Override public void onRequestPermissionsResult(int r, @NonNull String[] p, @NonNull int[] g) {
        super.onRequestPermissionsResult(r, p, g);
        if (r == PERMISSION_CODE && g.length > 0 && g[0] == PackageManager.PERMISSION_GRANTED) getLocation();
    }
}