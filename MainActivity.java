package com.guventasir.asistan;

import android.Manifest;
import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.AlarmClock;
import android.provider.CalendarContract;
import android.provider.ContactsContract;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final Locale TR = new Locale("tr", "TR");

    private WebView web;
    private TextToSpeech tts;
    private boolean ttsHazir = false;
    private SpeechRecognizer dinleyici;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService arka = Executors.newCachedThreadPool();
    private SharedPreferences kayit;
    private String sonParca = "";
    private long sonSeviye = 0;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().setStatusBarColor(Color.BLACK);
        getWindow().setNavigationBarColor(Color.BLACK);
        kayit = getSharedPreferences("asistan", MODE_PRIVATE);

        web = new WebView(this);
        web.setBackgroundColor(Color.BLACK);
        setContentView(web);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("file".equals(u.getScheme())) return false;
                disariAc(new Intent(Intent.ACTION_VIEW, u));
                return true;
            }
        });
        web.addJavascriptInterface(new Kopru(), "Android");
        web.loadUrl("file:///android_asset/index.html");

        tts = new TextToSpeech(this, durum -> {
            if (durum == TextToSpeech.SUCCESS) {
                int r = tts.setLanguage(TR);
                ttsHazir = r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED;
                tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                    @Override public void onStart(String id) {
                        if (id.endsWith("_0")) js("onSpeakStart()");
                    }
                    @Override public void onDone(String id) {
                        if (id.endsWith("_son")) js("onSpeakEnd()");
                    }
                    @Override public void onError(String id) { js("onSpeakEnd()"); }
                    @Override public void onStop(String id, boolean interrupted) { js("onSpeakEnd()"); }
                });
            }
            js("onTtsReady(" + ttsHazir + ")");
        });

        List<String> izin = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            izin.add(Manifest.permission.RECORD_AUDIO);
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED)
            izin.add(Manifest.permission.READ_CONTACTS);
        if (!izin.isEmpty()) requestPermissions(izin.toArray(new String[0]), 1);
    }

    @Override
    public void onRequestPermissionsResult(int kod, String[] izinler, int[] sonuc) {
        js("onPermissions()");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (dinleyici != null) dinleyici.cancel();
        js("onPauseApp()");
    }

    @Override
    protected void onResume() {
        super.onResume();
        js("onResumeApp()");
    }

    @Override
    protected void onDestroy() {
        if (tts != null) tts.shutdown();
        if (dinleyici != null) dinleyici.destroy();
        arka.shutdownNow();
        super.onDestroy();
    }

    // ---------------- yardimcilar ----------------
    private void js(String kod) {
        ui.post(() -> { if (web != null) web.evaluateJavascript(kod, null); });
    }

    private static String q(String s) {
        return JSONObject.quote(s == null ? "" : s);
    }

    private String disariAc(Intent i) {
        try {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
            return "ok";
        } catch (ActivityNotFoundException e) {
            return "Bu islem icin telefonda uygun uygulama bulunamadi.";
        } catch (Exception e) {
            return "Hata: " + e.getMessage();
        }
    }

    private boolean cevrimici() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        Network n = cm.getActiveNetwork();
        if (n == null) return false;
        NetworkCapabilities c = cm.getNetworkCapabilities(n);
        return c != null && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && c.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private static String whatsappNumarasi(String numara) {
        String r = numara.replaceAll("[^0-9]", "");
        if (r.startsWith("00")) r = r.substring(2);
        if (r.startsWith("0")) r = "90" + r.substring(1);
        if (r.length() == 10 && r.startsWith("5")) r = "90" + r;
        return r;
    }

    private void dinlemeyiBaslat() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 2);
            js("onListenError('izin')");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            js("onListenError('yok')");
            return;
        }
        if (dinleyici == null) {
            dinleyici = SpeechRecognizer.createSpeechRecognizer(this);
            dinleyici.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle b) { sonParca = ""; js("onListenStart()"); }
                @Override public void onBeginningOfSpeech() { }
                @Override public void onRmsChanged(float rms) {
                    long simdi = System.currentTimeMillis();
                    if (simdi - sonSeviye > 60) { sonSeviye = simdi; js("onLevel(" + rms + ")"); }
                }
                @Override public void onBufferReceived(byte[] b) { }
                @Override public void onEndOfSpeech() { js("onListenEnd()"); }
                @Override public void onError(int hata) {
                    if (hata == SpeechRecognizer.ERROR_NO_MATCH && !sonParca.isEmpty()) {
                        js("onListenResult(" + q(sonParca) + ")");
                    } else {
                        js("onListenError('" + hata + "')");
                    }
                }
                @Override public void onResults(Bundle b) {
                    ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    String m = (l != null && !l.isEmpty()) ? l.get(0) : sonParca;
                    js("onListenResult(" + q(m) + ")");
                }
                @Override public void onPartialResults(Bundle b) {
                    ArrayList<String> l = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (l != null && !l.isEmpty() && !l.get(0).isEmpty()) {
                        sonParca = l.get(0);
                        js("onPartial(" + q(sonParca) + ")");
                    }
                }
                @Override public void onEvent(int t, Bundle b) { }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "tr-TR");
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        i.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        i.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L);
        if (!cevrimici()) i.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        dinleyici.startListening(i);
    }

    private List<String> parcala(String metin, int sinir) {
        List<String> p = new ArrayList<>();
        String[] cumleler = metin.split("(?<=[.!?\\n])");
        StringBuilder b = new StringBuilder();
        for (String c : cumleler) {
            if (b.length() + c.length() > sinir && b.length() > 0) { p.add(b.toString()); b.setLength(0); }
            if (c.length() > sinir) {
                for (int k = 0; k < c.length(); k += sinir) p.add(c.substring(k, Math.min(c.length(), k + sinir)));
            } else b.append(c);
        }
        if (b.length() > 0) p.add(b.toString());
        return p;
    }

    // ---------------- JavaScript koprusu ----------------
    private class Kopru {

        @JavascriptInterface public boolean isOnline() { return cevrimici(); }

        @JavascriptInterface public String getData(String anahtar) { return kayit.getString(anahtar, ""); }

        @JavascriptInterface public void setData(String anahtar, String deger) {
            kayit.edit().putString(anahtar, deger).apply();
        }

        @JavascriptInterface public void speak(String metin, float hiz) {
            ui.post(() -> {
                if (!ttsHazir || metin == null || metin.trim().isEmpty()) { js("onSpeakEnd()"); return; }
                tts.setSpeechRate(hiz);
                List<String> p = parcala(metin, 3000);
                String kok = "s" + System.currentTimeMillis();
                for (int k = 0; k < p.size(); k++) {
                    String id = kok + "_" + k + (k == p.size() - 1 ? "_son" : "");
                    if (k == 0 && p.size() == 1) id = kok + "_0_son";
                    tts.speak(p.get(k), k == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD, null, id);
                }
            });
        }

        @JavascriptInterface public void stopSpeaking() { ui.post(() -> { if (tts != null) tts.stop(); }); }

        @JavascriptInterface public void listen() { ui.post(MainActivity.this::dinlemeyiBaslat); }

        @JavascriptInterface public void stopListening() {
            ui.post(() -> { if (dinleyici != null) dinleyici.stopListening(); });
        }

        @JavascriptInterface public void claude(String anahtar, String govde, String cbId) {
            arka.execute(() -> {
                int kod = 0;
                String cevap;
                HttpURLConnection c = null;
                try {
                    c = (HttpURLConnection) new URL("https://api.anthropic.com/v1/messages").openConnection();
                    c.setRequestMethod("POST");
                    c.setConnectTimeout(15000);
                    c.setReadTimeout(90000);
                    c.setDoOutput(true);
                    c.setRequestProperty("content-type", "application/json");
                    c.setRequestProperty("x-api-key", anahtar);
                    c.setRequestProperty("anthropic-version", "2023-06-01");
                    try (OutputStream o = c.getOutputStream()) { o.write(govde.getBytes(StandardCharsets.UTF_8)); }
                    kod = c.getResponseCode();
                    InputStream in = kod >= 400 ? c.getErrorStream() : c.getInputStream();
                    ByteArrayOutputStream b = new ByteArrayOutputStream();
                    if (in != null) {
                        byte[] t = new byte[8192];
                        int n;
                        while ((n = in.read(t)) > 0) b.write(t, 0, n);
                        in.close();
                    }
                    cevap = b.toString("UTF-8");
                } catch (Exception e) {
                    cevap = "{\"baglanti_hatasi\":" + q(String.valueOf(e.getMessage())) + "}";
                } finally {
                    if (c != null) c.disconnect();
                }
                js("onClaude(" + q(cbId) + "," + kod + "," + q(cevap) + ")");
            });
        }

        // ---- telefon islemleri ----
        @JavascriptInterface public String dial(String numara) {
            return disariAc(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(numara))));
        }

        @JavascriptInterface public String sms(String numara, String metin) {
            Intent i = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(numara)));
            i.putExtra("sms_body", metin);
            return disariAc(i);
        }

        @JavascriptInterface public String whatsapp(String numara, String metin) {
            String n = numara == null ? "" : whatsappNumarasi(numara);
            String adres = "https://api.whatsapp.com/send?" + (n.isEmpty() ? "" : "phone=" + n + "&")
                    + "text=" + Uri.encode(metin == null ? "" : metin);
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(adres));
            PackageManager pm = getPackageManager();
            for (String paket : new String[]{"com.whatsapp", "com.whatsapp.w4b"}) {
                if (pm.getLaunchIntentForPackage(paket) != null) { i.setPackage(paket); break; }
            }
            return disariAc(i);
        }

        @JavascriptInterface public String share(String metin) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, metin);
            return disariAc(Intent.createChooser(i, "Paylas"));
        }

        @JavascriptInterface public String openApp(String ad) {
            String aranan = ad.toLowerCase(TR).trim();
            PackageManager pm = getPackageManager();
            Intent ana = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> liste = pm.queryIntentActivities(ana, 0);
            ResolveInfo bulunan = null;
            for (ResolveInfo r : liste) {
                String etiket = String.valueOf(r.loadLabel(pm)).toLowerCase(TR);
                if (etiket.equals(aranan)) { bulunan = r; break; }
                if (bulunan == null && (etiket.contains(aranan) || aranan.contains(etiket))) bulunan = r;
            }
            if (bulunan == null) return "'" + ad + "' adinda uygulama bulunamadi.";
            Intent i = pm.getLaunchIntentForPackage(bulunan.activityInfo.packageName);
            if (i == null) return "Uygulama acilamadi.";
            String s = disariAc(i);
            return "ok".equals(s) ? bulunan.loadLabel(pm) + " acildi." : s;
        }

        @JavascriptInterface public String alarm(int saat, int dakika, String etiket) {
            Intent i = new Intent(AlarmClock.ACTION_SET_ALARM);
            i.putExtra(AlarmClock.EXTRA_HOUR, saat);
            i.putExtra(AlarmClock.EXTRA_MINUTES, dakika);
            if (etiket != null && !etiket.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, etiket);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            return disariAc(i);
        }

        @JavascriptInterface public String timer(int saniye, String etiket) {
            Intent i = new Intent(AlarmClock.ACTION_SET_TIMER);
            i.putExtra(AlarmClock.EXTRA_LENGTH, saniye);
            if (etiket != null && !etiket.isEmpty()) i.putExtra(AlarmClock.EXTRA_MESSAGE, etiket);
            i.putExtra(AlarmClock.EXTRA_SKIP_UI, true);
            return disariAc(i);
        }

        @JavascriptInterface public String calendar(String baslik, double baslangic, double bitis, String yer) {
            Intent i = new Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI);
            i.putExtra(CalendarContract.Events.TITLE, baslik);
            i.putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, (long) baslangic);
            i.putExtra(CalendarContract.EXTRA_EVENT_END_TIME, (long) bitis);
            if (yer != null && !yer.isEmpty()) i.putExtra(CalendarContract.Events.EVENT_LOCATION, yer);
            return disariAc(i);
        }

        @JavascriptInterface public String maps(String adres) {
            return disariAc(new Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(adres))));
        }

        @JavascriptInterface public String openUrl(String adres) {
            if (!adres.startsWith("http://") && !adres.startsWith("https://")) adres = "https://" + adres;
            return disariAc(new Intent(Intent.ACTION_VIEW, Uri.parse(adres)));
        }

        @JavascriptInterface public String findContact(String ad) {
            if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
                ui.post(() -> requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, 3));
                return "IZIN_YOK";
            }
            JSONArray sonuc = new JSONArray();
            String[] alanlar = {ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER};
            try (Cursor c = getContentResolver().query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI, alanlar,
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " LIKE ?",
                    new String[]{"%" + ad + "%"},
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC")) {
                List<String> gorulen = new ArrayList<>();
                while (c != null && c.moveToNext() && sonuc.length() < 6) {
                    String isim = c.getString(0);
                    String no = c.getString(1);
                    String anahtar = isim + "|" + no.replaceAll("[^0-9]", "");
                    if (gorulen.contains(anahtar)) continue;
                    gorulen.add(anahtar);
                    JSONObject o = new JSONObject();
                    o.put("ad", isim);
                    o.put("numara", no);
                    sonuc.put(o);
                }
            } catch (Exception e) {
                return "[]";
            }
            return sonuc.toString();
        }
    }
}
