package com.example.ui.map;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.StringRes;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.example.R;
import com.example.data.model.CloudModels;
import com.example.data.prefs.PreferencesManager;
import com.example.data.remote.BafRadarFetcher;
import com.example.databinding.FragmentWeatherMapBinding;
import com.example.ui.cards.CardExportHelper;
import com.example.ui.common.CloudLiveConfigManager;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import okhttp3.HttpUrl;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * KWB Weather Models — Clean Image-First Live Radar, Satellite & Global Wind Viewer.
 *
 * Features:
 * 1. Clean Image-Only Extraction:
 *    - Link 1 (BAF Radar): extracts the live BAF Doppler Radar image directly (zero website chrome)
 *      via BafRadarFetcher, with a clean JS DOM image isolator fallback if the portal layout shifts.
 *    - Link 2 (CyclonicWX IR): extracts the direct Meteosat-9 IR PNG from cyclonicwx.com/floater/bofb/ir/.
 *    - Link 3 (AfriWX Live Satellite HD): renders the full-resolution composite satellite PNG directly.
 *    - Link 6 (Squall.cloud): uses official ?embed=1 chromeless satellite mode.
 *    - Link 4 (Weather.com): blocks ads/trackers and hides header/footer/cookie overlays via clean CSS.
 * 2. True Optical Zoom:
 *    - Native 2-finger pinch zoom (up to 10x) PLUS floating + / − zoom controls that scale original
 *      high-resolution pixels cleanly without blurry digital pixelation.
 * 3. Long-Press & 1-Tap Image Download:
 *    - Long-pressing any radar/satellite map (or tapping the download icon) saves the original
 *      high-resolution map image (or live viewport snapshot for WebGL canvases) straight to Gallery
 *      (Pictures/Kaktarua) using zero-permission scoped MediaStore.
 */
public class WeatherMapFragment extends Fragment {

    private static final String STATE_MODEL_INDEX = "kwb_active_model_index";
    private static final String STATE_FULLSCREEN = "kwb_fullscreen";
    private static final int MAX_WARM_WEBVIEWS = 2;

    private static final ExecutorService IO_EXECUTOR = Executors.newFixedThreadPool(2);
    private static final OkHttpClient HTTP_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build();

    private static final Pattern CYCLONIC_IMG_ID_PATTERN = Pattern.compile(
            "<img[^>]*\\bid\\s*=\\s*[\"']img[\"'][^>]*\\bsrc\\s*=\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CYCLONIC_SAT_SRC_PATTERN = Pattern.compile(
            "src\\s*=\\s*[\"']([^\"']*/data/sat/[^\"']+\\.(?:png|jpe?g|webp))[\"']",
            Pattern.CASE_INSENSITIVE);

    private static final Set<String> BLOCKED_AD_HOSTS = new HashSet<>(Arrays.asList(
            "doubleclick.net",
            "googlesyndication.com",
            "googleadservices.com",
            "googletagmanager.com",
            "google-analytics.com",
            "amazon-adsystem.com",
            "adnxs.com",
            "criteo.com",
            "criteo.net",
            "taboola.com",
            "outbrain.com",
            "pubmatic.com",
            "rubiconproject.com",
            "openx.net",
            "adsrvr.org",
            "casalemedia.com",
            "scorecardresearch.com",
            "quantserve.com",
            "facebook.net",
            "connect.facebook.net",
            "chartbeat.net",
            "hotjar.com",
            "moatads.com",
            "krxd.net",
            "bluekai.com",
            "demdex.net",
            "omtrdc.net",
            "bounceexchange.com",
            "permutive.com",
            "branch.io",
            "sentry.io",
            "segment.io",
            "segment.com",
            "mixpanel.com",
            "amplitude.com",
            "fullstory.com",
            "intercom.io",
            "hubspot.com",
            "clarity.ms",
            "datadoghq.com",
            "newrelic.com",
            "pendo.io",
            "launchdarkly.com",
            "events.mapbox.com"
    ));

    private enum ModelMode {
        BAF_RADAR_IMAGE,
        CYCLONICWX_IMAGE,
        DIRECT_IMAGE,
        WEATHER_COM_CLEAN,
        INTERACTIVE_WEBVIEW,
        CUSTOM_TAB_WEBGL
    }

    private static final class WeatherModelItem {
        @StringRes final int labelRes;
        @Nullable final String customLabel;
        final String key;
        final String url;
        final ModelMode mode;
        final String host;
        final String baseOrigin;

        WeatherModelItem(@StringRes int labelRes, String key, String url, ModelMode mode, String host, String baseOrigin) {
            this.labelRes = labelRes;
            this.customLabel = null;
            this.key = key;
            this.url = url;
            this.mode = mode;
            this.host = host;
            this.baseOrigin = baseOrigin;
        }

        WeatherModelItem(@NonNull String customLabel, String key, String url, ModelMode mode, String host, String baseOrigin) {
            this.labelRes = 0;
            this.customLabel = customLabel;
            this.key = key;
            this.url = url;
            this.mode = mode;
            this.host = host;
            this.baseOrigin = baseOrigin;
        }

        @NonNull
        String resolveLabel(@NonNull Context context) {
            if (customLabel != null && !customLabel.trim().isEmpty()) {
                return customLabel.trim();
            }
            return labelRes != 0 ? context.getString(labelRes) : key;
        }
    }

    private static final WeatherModelItem[] BASE_MODELS = new WeatherModelItem[] {
            new WeatherModelItem(
                    R.string.kwb_model_radar_1,
                    "baf_radar",
                    "https://met.baf.mil.bd/Radar",
                    ModelMode.BAF_RADAR_IMAGE,
                    "met.baf.mil.bd",
                    "https://met.baf.mil.bd/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_sat_1,
                    "cyclonicwx_ir",
                    "https://cyclonicwx.com/floater/bofb/ir/",
                    ModelMode.CYCLONICWX_IMAGE,
                    "cyclonicwx.com",
                    "https://cyclonicwx.com/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_himawari_natural,
                    "cira_himawari",
                    "https://slider.cira.colostate.edu/?sat=himawari&sec=full_disk&x=2390&y=6220&z=4&angle=0&im=6&ts=1&st=0&et=0&speed=250&motion=loop&maps%5Bborders%5D=white&maps%5Bcountry_labels%5D=gold&maps%5Bcountries%5D=black&maps%5Bcoastlines%5D=gold&maps%5Bstate_labels%5D=gold&maps%5Bstates%5D=black&maps%5Bcities%5D=black&maps%5Blat%5D=white&mops%5Bstate_labels%5D=0&mhidden%5Bborders%5D=1&mhidden%5Bstates%5D=1&p%5B0%5D=natural_color&opacity%5B0%5D=1&pause=20230322091000&slider=-1&hide_controls=0&mouse_draw=0&follow_feature=0&follow_hide=0&s=rammb-slider&draw_color=FFD700&draw_width=6",
                    ModelMode.INTERACTIVE_WEBVIEW,
                    "slider.cira.colostate.edu",
                    "https://slider.cira.colostate.edu/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_sat_lightning,
                    "weathernerds_ir",
                    "https://www.weathernerds.org/satellite/?initsatsrc=On&initsatname=Himawari&initsattype=ir&initcscheme=ir2&initimdimx=751&initimdimy=780&initrange=31.500:-292.000:2.500:-258.500&initloop=True&initnframes=50&initlightningge=On&initlightninggw=Off&initltngfed=Off&initltngtoe=Off&initinterstates=On&initwarnings=On&initlatlon=On&initascatb=Off&initascatc=Off&initascatambb=Off&initascatambc=Off&initsst=Off&initecens=Off&initgefs=Off",
                    ModelMode.INTERACTIVE_WEBVIEW,
                    "www.weathernerds.org",
                    "https://www.weathernerds.org/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_bd_rain_radar,
                    "weatherandradar_bd",
                    "https://www.weatherandradar.com/weather-map/thakurgaon/4309483?center=23.76,89.6&placemark=26.031,88.4699&zoom=7&tz=Asia%2FDhaka",
                    ModelMode.WEATHER_COM_CLEAN,
                    "www.weatherandradar.com",
                    "https://www.weatherandradar.com/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_sat_2,
                    "afriwx_sat_hd",
                    "https://afriwx.co.za/satellite/satellite-night-day-composite-east-spectracolor-spectrachrome.png?fbclid=IwAR33kgUiT2mhH8x1wReKg953MZV5rEzQSP8dxNCFny81ZJmUM-Z7jK20n9M",
                    ModelMode.DIRECT_IMAGE,
                    "afriwx.co.za",
                    "https://afriwx.co.za/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_radar_2,
                    "weathercom_radar",
                    "https://weather.com/bd/dhaka/dhaka/locality/bangsal/radar",
                    ModelMode.WEATHER_COM_CLEAN,
                    "weather.com",
                    "https://weather.com/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_wind,
                    "nullschool_wind",
                    "https://earth.nullschool.net/#current/wind/surface/level/orthographic=-274.48,21.04,750",
                    ModelMode.INTERACTIVE_WEBVIEW,
                    "earth.nullschool.net",
                    "https://earth.nullschool.net/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_sat_3,
                    "squall_sat",
                    "https://squall.cloud/sat?embed=1#india/ir",
                    ModelMode.INTERACTIVE_WEBVIEW,
                    "squall.cloud",
                    "https://squall.cloud/"
            ),
            new WeatherModelItem(
                    R.string.kwb_model_xweather,
                    "xweather_live",
                    "https://live.xweather.com/?c=24.0416%2C90.7692%2C6.00%2C0%2C0&s=N4IgNghgngpgTgZxALlAcxgO3hMLQIQAuMYYAliQLQYD2AxrWLXPiAqTPSQCYpFwArjAA07GESLlMaJKgC%2Bi%2BWIBmDQXJAZscXCHlA",
                    ModelMode.CUSTOM_TAB_WEBGL,
                    "live.xweather.com",
                    "https://live.xweather.com/"
            )
    };

    private final List<WeatherModelItem> activeModels = new ArrayList<>();
    private String lastCloudRadarSignature = "";

    private FragmentWeatherMapBinding binding;
    private final List<TextView> chipViews = new ArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CloudLiveConfigManager.ConfigListener liveConfigListener = (cfg, bypass) -> {
        if (isAdded() && binding != null) {
            mainHandler.post(() -> syncCloudRadarModels(cfg));
        }
    };
    private final LinkedHashMap<Integer, WebView> warmWebViews = new LinkedHashMap<>(4, 0.75f, true);
    private final Map<Integer, String> resolvedImageUrls = new HashMap<>();
    private final Set<Integer> opticalViewportModels = new HashSet<>();
    private final Set<Integer> erroredModels = new HashSet<>();

    private int activeModelIndex = 0;
    private boolean isFullscreen = false;
    private Runnable hideLoadingGuard;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        binding = FragmentWeatherMapBinding.inflate(inflater, container, false);
        return binding.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        rebuildActiveModelsList(CloudLiveConfigManager.getCurrentConfig(requireContext()));

        if (savedInstanceState != null) {
            activeModelIndex = Math.max(0, Math.min(activeModels.size() - 1,
                    savedInstanceState.getInt(STATE_MODEL_INDEX, 0)));
            isFullscreen = savedInstanceState.getBoolean(STATE_FULLSCREEN, false);
        }

        prefetchModelDns();
        buildModelChips();
        CloudLiveConfigManager.addListener(liveConfigListener);

        binding.btnModelDownload.setOnClickListener(v -> promptSaveCurrentModelImage(null));
        binding.btnFsDownload.setOnClickListener(v -> promptSaveCurrentModelImage(null));

        binding.btnModelReload.setOnClickListener(v -> reloadCurrentModel());
        binding.btnFsReload.setOnClickListener(v -> reloadCurrentModel());

        binding.btnModelFullscreen.setOnClickListener(v -> setFullscreenMode(true));
        binding.btnFsExit.setOnClickListener(v -> setFullscreenMode(false));

        binding.btnModelOpenBrowser.setOnClickListener(v -> openCurrentModelInBrowser());
        binding.btnModelErrorBrowser.setOnClickListener(v -> openCurrentModelInBrowser());
        binding.btnModelRetry.setOnClickListener(v -> reloadCurrentModel());
        binding.btnLaunchCustomTab.setOnClickListener(v -> {
            if (activeModelIndex >= 0 && activeModelIndex < activeModels.size()) {
                launchInAppCustomTab(activeModels.get(activeModelIndex).url);
            }
        });

        binding.btnMapZoomIn.setOnClickListener(v -> performZoom(true));
        binding.btnMapZoomOut.setOnClickListener(v -> performZoom(false));

        setFullscreenMode(isFullscreen);
        selectModel(activeModelIndex, false, false);
    }

    private void rebuildActiveModelsList(@NonNull CloudModels.AppLiveControlConfig cfg) {
        activeModels.clear();
        activeModels.addAll(Arrays.asList(BASE_MODELS));
        String sig = "";
        if (cfg.customRadarEnabled && cfg.customRadarUrl != null
                && (cfg.customRadarUrl.startsWith("https://") || cfg.customRadarUrl.startsWith("http://"))) {
            boolean isBn = new PreferencesManager(requireContext()).isBengali();
            String label = isBn ? cfg.customRadarNameBn : cfg.customRadarNameEn;
            if (label == null || label.trim().isEmpty()) {
                label = isBn ? cfg.customRadarNameEn : cfg.customRadarNameBn;
            }
            if (label == null || label.trim().isEmpty()) {
                label = isBn ? "বিশেষ লাইভ রাডার" : "Live Cloud Radar";
            }
            String url = cfg.customRadarUrl.trim();
            Uri parsed = Uri.parse(url);
            String host = parsed.getHost() != null ? parsed.getHost() : "";
            String origin = (parsed.getScheme() != null && !host.isEmpty())
                    ? (parsed.getScheme() + "://" + host + "/") : "https://kaktarua.org/";
            activeModels.add(new WeatherModelItem(label.trim(), "cloud_custom_radar", url,
                    ModelMode.INTERACTIVE_WEBVIEW, host, origin));
            sig = label.trim() + "|" + url;
        }
        lastCloudRadarSignature = sig;
    }

    private void syncCloudRadarModels(@NonNull CloudModels.AppLiveControlConfig cfg) {
        if (!isAdded() || binding == null) return;
        String prevSig = lastCloudRadarSignature;
        rebuildActiveModelsList(cfg);
        if (!prevSig.equals(lastCloudRadarSignature)) {
            int customIdx = BASE_MODELS.length;
            WebView oldCustom = warmWebViews.remove(customIdx);
            if (oldCustom != null) {
                binding.webContainer.removeView(oldCustom);
                destroyWebViewSafely(oldCustom);
            }
            if (activeModelIndex >= activeModels.size()) {
                activeModelIndex = 0;
            }
            buildModelChips();
            selectModel(activeModelIndex, activeModelIndex == customIdx, false);
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putInt(STATE_MODEL_INDEX, activeModelIndex);
        outState.putBoolean(STATE_FULLSCREEN, isFullscreen);
    }

    private void prefetchModelDns() {
        final List<WeatherModelItem> snapshot = new ArrayList<>(activeModels);
        IO_EXECUTOR.execute(() -> {
            for (WeatherModelItem m : snapshot) {
                if (m.host == null || m.host.isEmpty()) continue;
                try {
                    InetAddress.getByName(m.host);
                } catch (Exception ignored) {}
            }
        });
    }

    private static boolean isBlockedAdHost(@Nullable String host) {
        if (host == null || host.isEmpty()) return false;
        String h = host.toLowerCase(Locale.ROOT);
        for (String blocked : BLOCKED_AD_HOSTS) {
            if (h.equals(blocked) || h.endsWith("." + blocked)) {
                return true;
            }
        }
        return false;
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView createConfiguredWebView(final int modelIndex) {
        WebView webView = new WebView(requireContext());
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        // Keep default LAYER_TYPE_NONE so Chromium uses native GPU compositing directly
        // without allocating a redundant double-blitted offscreen FBO (prevents WebGL lag & GPU OOM).
        webView.setBackgroundColor(0xFF0B1220);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            webView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_BOUND, true);
        }

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setSupportZoom(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setAllowContentAccess(true);
        settings.setJavaScriptCanOpenWindowsAutomatically(false);
        settings.setGeolocationEnabled(false);
        settings.setNeedInitialFocus(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        try {
            String defaultUa = settings.getUserAgentString();
            if (defaultUa != null && !defaultUa.isEmpty()) {
                String cleanUa = defaultUa.replace("; wv)", ")").replace("Version/4.0 ", "");
                settings.setUserAgentString(cleanUa);
            }
        } catch (Exception ignored) {}

        CookieManager cookieManager = CookieManager.getInstance();
        cookieManager.setAcceptCookie(true);
        cookieManager.setAcceptThirdPartyCookies(webView, true);

        // Long-press anywhere on the map/radar/satellite image to download to Gallery
        webView.setOnLongClickListener(v -> {
            if (!isAdded() || binding == null || activeModelIndex != modelIndex) return false;
            String hitUrl = null;
            try {
                WebView.HitTestResult hit = webView.getHitTestResult();
                if (hit != null && (hit.getType() == WebView.HitTestResult.IMAGE_TYPE
                        || hit.getType() == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE)) {
                    String extra = hit.getExtra();
                    if (extra != null && (extra.startsWith("http://") || extra.startsWith("https://"))) {
                        hitUrl = extra;
                    }
                }
            } catch (Exception ignored) {}
            promptSaveCurrentModelImage(hitUrl);
            return true;
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (binding == null || activeModelIndex != modelIndex) return;
                if (newProgress >= 100) {
                    binding.progressModelLoad.setVisibility(View.GONE);
                    binding.cardModelLoading.setVisibility(View.GONE);
                } else {
                    binding.progressModelLoad.setVisibility(View.VISIBLE);
                    binding.progressModelLoad.setProgress(newProgress);
                    if (newProgress >= 85 && !opticalViewportModels.contains(modelIndex)) {
                        binding.cardModelLoading.setVisibility(View.GONE);
                    }
                }
            }
        });

        webView.setWebViewClient(new WebViewClient() {
            @Nullable
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                if (uri != null && isBlockedAdHost(uri.getHost())) {
                    // Always return a fresh InputStream per intercepted request (never share a static stream across IO threads)
                    return new WebResourceResponse("text/plain", "utf-8", new ByteArrayInputStream(new byte[0]));
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request != null ? request.getUrl() : null;
                if (uri == null) return false;
                String scheme = uri.getScheme();
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    return false;
                }
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (Exception ignored) {}
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                super.onPageStarted(view, url, favicon);
                erroredModels.remove(modelIndex);
                if (binding == null || activeModelIndex != modelIndex) return;
                binding.cardModelError.setVisibility(View.GONE);
                binding.progressModelLoad.setVisibility(View.VISIBLE);
                binding.progressModelLoad.setProgress(15);
            }

            @Override
            public void onPageCommitVisible(WebView view, String url) {
                super.onPageCommitVisible(view, url);
                if (binding == null || activeModelIndex != modelIndex) return;
                // For optical image viewports, smoothly hand off to the matching in-page CSS spinner
                // that stays spinning until the high-resolution image fires onload.
                // For interactive WebGL maps, keep the native CircularProgressIndicator spinning until onPageFinished.
                if (opticalViewportModels.contains(modelIndex)) {
                    binding.cardModelLoading.setVisibility(View.GONE);
                }
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (binding == null || modelIndex < 0 || modelIndex >= activeModels.size()) return;
                WeatherModelItem item = activeModels.get(modelIndex);
                if (item.mode == ModelMode.WEATHER_COM_CLEAN) {
                    injectWeatherComCleanCss(view);
                } else if ((item.mode == ModelMode.BAF_RADAR_IMAGE || item.mode == ModelMode.CYCLONICWX_IMAGE)
                        && !opticalViewportModels.contains(modelIndex)) {
                    // Fallback DOM isolator when direct HTML fetch didn't extract the image URL
                    isolatePrimaryRadarImageInDom(view, modelIndex);
                }

                if (activeModelIndex == modelIndex) {
                    binding.progressModelLoad.setVisibility(View.GONE);
                    binding.cardModelLoading.setVisibility(View.GONE);
                    if (!erroredModels.contains(modelIndex)) {
                        binding.cardModelError.setVisibility(View.GONE);
                    }
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                super.onReceivedError(view, request, error);
                if (request == null || !request.isForMainFrame()) return;
                erroredModels.add(modelIndex);
                if (binding != null && activeModelIndex == modelIndex) {
                    showModelError();
                }
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // Play Policy compliance: never bypass SSL verification automatically.
                handler.cancel();
                erroredModels.add(modelIndex);
                if (binding != null && activeModelIndex == modelIndex) {
                    showModelError();
                }
            }

            @Override
            public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                // Gracefully recover if a heavy WebGL map (e.g. Live XWeather) triggers renderer OOM
                // instead of letting Android crash the host application.
                if (warmWebViews.get(modelIndex) == view) {
                    warmWebViews.remove(modelIndex);
                }
                if (binding != null) {
                    binding.webContainer.removeView(view);
                }
                destroyWebViewSafely(view);
                erroredModels.add(modelIndex);
                if (binding != null && activeModelIndex == modelIndex) {
                    showModelError();
                }
                return true;
            }
        });

        return webView;
    }

    private void buildModelChips() {
        if (binding == null) return;
        binding.containerModelChips.removeAllViews();
        chipViews.clear();

        float density = getResources().getDisplayMetrics().density;
        int padH = Math.round(14 * density);
        int padV = Math.round(8 * density);
        int gap = Math.round(8 * density);
        int minHeight = Math.round(36 * density);

        for (int i = 0; i < activeModels.size(); i++) {
            final int index = i;
            TextView chip = new TextView(requireContext());
            chip.setText(activeModels.get(i).resolveLabel(requireContext()));
            chip.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            chip.setSingleLine(true);
            chip.setMinHeight(minHeight);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(padH, padV, padH, padV);
            chip.setClickable(true);
            chip.setFocusable(true);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            if (i < activeModels.size() - 1) {
                lp.setMarginEnd(gap);
            }
            chip.setLayoutParams(lp);
            chip.setOnClickListener(v -> selectModel(index, false, true));

            binding.containerModelChips.addView(chip);
            chipViews.add(chip);
        }
        updateChipStyles();
    }

    private void updateChipStyles() {
        if (!isAdded()) return;
        int activeTextColor = ContextCompat.getColor(requireContext(), android.R.color.white);
        int inactiveTextColor = ContextCompat.getColor(requireContext(), R.color.md_on_surface);

        for (int i = 0; i < chipViews.size(); i++) {
            TextView chip = chipViews.get(i);
            boolean active = (i == activeModelIndex);
            chip.setBackgroundResource(active ? R.drawable.bg_map_pill_active : R.drawable.bg_model_chip_inactive);
            chip.setTextColor(active ? activeTextColor : inactiveTextColor);
            chip.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        }

        if (binding != null && activeModelIndex >= 0 && activeModelIndex < chipViews.size()) {
            final View activeChip = chipViews.get(activeModelIndex);
            binding.scrollModelChips.post(() -> {
                if (binding == null) return;
                int scrollX = activeChip.getLeft() - (binding.scrollModelChips.getWidth() / 2) + (activeChip.getWidth() / 2);
                binding.scrollModelChips.smoothScrollTo(Math.max(0, scrollX), 0);
            });
        }
    }

    private void selectModel(int index, boolean forceReload) {
        selectModel(index, forceReload, false);
    }

    private void selectModel(int index, boolean forceReload, boolean triggeredByUserTap) {
        if (binding == null || index < 0 || index >= activeModels.size()) return;
        activeModelIndex = index;
        WeatherModelItem model = activeModels.get(index);
        String resolvedLabel = model.resolveLabel(requireContext());

        binding.tvActiveModelSubtitle.setText(resolvedLabel);
        updateChipStyles();

        if (hideLoadingGuard != null) {
            mainHandler.removeCallbacks(hideLoadingGuard);
        }

        // Heavy 3D WebGL maps like Live XWeather crash Android's in-process WebView GPU thread
        // on many devices. Run them in an isolated, hardware-accelerated Chrome Custom Tab instead!
        if (model.mode == ModelMode.CUSTOM_TAB_WEBGL) {
            for (WebView wv : warmWebViews.values()) {
                wv.setVisibility(View.GONE);
                wv.onPause();
            }
            binding.cardModelError.setVisibility(View.GONE);
            binding.cardModelLoading.setVisibility(View.GONE);
            binding.progressModelLoad.setVisibility(View.GONE);
            binding.layoutMapZoomControls.setVisibility(View.GONE);
            binding.tvCustomTabTitle.setText(resolvedLabel);
            binding.cardCustomTabLauncher.setVisibility(View.VISIBLE);
            if (triggeredByUserTap || forceReload) {
                launchInAppCustomTab(model.url);
            }
            return;
        }

        binding.cardCustomTabLauncher.setVisibility(View.GONE);
        binding.layoutMapZoomControls.setVisibility(View.VISIBLE);

        // Pause & hide all other warm WebViews; strictly evict any other heavy WebGL WebView
        // so Nullschool / Squall / Weather.com never compete for GPU RAM.
        boolean targetIsHeavy = isHeavyWebGlModel(index);
        List<Integer> heavyToEvict = new ArrayList<>();
        for (Map.Entry<Integer, WebView> entry : warmWebViews.entrySet()) {
            int key = entry.getKey();
            WebView wv = entry.getValue();
            if (key != index) {
                if (targetIsHeavy && isHeavyWebGlModel(key)) {
                    heavyToEvict.add(key);
                } else {
                    wv.setVisibility(View.GONE);
                    wv.onPause();
                }
            }
        }
        for (Integer evictKey : heavyToEvict) {
            WebView oldHeavy = warmWebViews.remove(evictKey);
            if (oldHeavy != null) {
                binding.webContainer.removeView(oldHeavy);
                destroyWebViewSafely(oldHeavy);
            }
        }

        WebView target = warmWebViews.get(index);
        boolean isNewWebView = (target == null);
        if (isNewWebView) {
            if (warmWebViews.size() >= MAX_WARM_WEBVIEWS) {
                Integer oldestKey = warmWebViews.keySet().iterator().next();
                WebView oldest = warmWebViews.remove(oldestKey);
                if (oldest != null) {
                    binding.webContainer.removeView(oldest);
                    destroyWebViewSafely(oldest);
                }
            }
            target = createConfiguredWebView(index);
            warmWebViews.put(index, target);
            binding.webContainer.addView(target);
        }

        target.setVisibility(View.VISIBLE);
        target.onResume();

        if (!isNewWebView && !forceReload && !erroredModels.contains(index)) {
            binding.cardModelError.setVisibility(View.GONE);
            binding.cardModelLoading.setVisibility(View.GONE);
            binding.progressModelLoad.setVisibility(View.GONE);
            return;
        }

        erroredModels.remove(index);
        opticalViewportModels.remove(index);
        resolvedImageUrls.remove(index);
        binding.cardModelError.setVisibility(View.GONE);
        binding.tvModelLoadingLabel.setText(resolvedLabel);
        binding.cardModelLoading.setVisibility(View.VISIBLE);
        binding.progressModelLoad.setVisibility(View.VISIBLE);
        binding.progressModelLoad.setProgress(15);

        hideLoadingGuard = () -> {
            if (binding != null && activeModelIndex == index) {
                binding.cardModelLoading.setVisibility(View.GONE);
            }
        };
        mainHandler.postDelayed(hideLoadingGuard, 9000L);

        final WebView webViewRef = target;
        switch (model.mode) {
            case BAF_RADAR_IMAGE:
                loadBafRadarCleanImage(index, webViewRef, forceReload);
                break;
            case CYCLONICWX_IMAGE:
                loadCyclonicWxCleanImage(index, webViewRef, forceReload);
                break;
            case DIRECT_IMAGE:
                resolvedImageUrls.put(index, model.url);
                opticalViewportModels.add(index);
                loadDirectImageOpticalViewport(webViewRef, model.url, model.baseOrigin,
                        resolvedLabel, forceReload);
                break;
            case WEATHER_COM_CLEAN:
            case INTERACTIVE_WEBVIEW:
            default:
                webViewRef.loadUrl(model.url);
                break;
        }
    }

    /**
     * Link 1 (BAF Radar): Extracts ONLY the live Bangladesh Air Force Doppler Radar image
     * (zero website banner, menu, or sidebars) and opens it in our crisp 10x optical zoom viewport.
     */
    private void loadBafRadarCleanImage(final int modelIndex, @NonNull final WebView webView, final boolean forceReload) {
        final String fallbackUrl = (modelIndex >= 0 && modelIndex < activeModels.size()) ? activeModels.get(modelIndex).url : "https://met.baf.mil.bd/Radar";
        BafRadarFetcher.fetchLatestRadarImages(new BafRadarFetcher.Callback() {
            @Override
            public void onSuccess(BafRadarFetcher.FetchResult result) {
                if (!isAdded() || binding == null || warmWebViews.get(modelIndex) != webView) return;
                if (result != null && result.images != null && !result.images.isEmpty()) {
                    String imgUrl = result.images.get(0).imageUrl;
                    if (imgUrl != null && !imgUrl.isEmpty()) {
                        resolvedImageUrls.put(modelIndex, imgUrl);
                        opticalViewportModels.add(modelIndex);
                        loadDirectImageOpticalViewport(webView, imgUrl, "https://met.baf.mil.bd/",
                                getString(R.string.kwb_model_radar_1), forceReload);
                        return;
                    }
                }
                // Fallback: load page and isolate primary radar image in DOM
                webView.loadUrl(fallbackUrl);
            }

            @Override
            public void onError(String message) {
                if (!isAdded() || binding == null || warmWebViews.get(modelIndex) != webView) return;
                // Fallback: load page and isolate primary radar image in DOM
                webView.loadUrl(fallbackUrl);
            }
        });
    }

    /**
     * Link 2 (CyclonicWX IR): Fetches the live Meteosat-9 Bay of Bengal IR PNG directly
     * so the user sees ONLY the pure high-resolution satellite image with optical zoom.
     */
    private void loadCyclonicWxCleanImage(final int modelIndex, @NonNull final WebView webView, final boolean forceReload) {
        final String pageUrl = (modelIndex >= 0 && modelIndex < activeModels.size())
                ? activeModels.get(modelIndex).url : "https://cyclonicwx.com/floater/bofb/ir/";
        IO_EXECUTOR.execute(() -> {
            String extractedUrl = null;
            Request req = new Request.Builder()
                    .url(pageUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                    .header("Cache-Control", "no-cache")
                    .build();
            try (Response resp = HTTP_CLIENT.newCall(req).execute()) {
                if (resp.isSuccessful() && resp.body() != null) {
                    String html = resp.body().string();
                    HttpUrl base = resp.request().url();
                    Matcher m1 = CYCLONIC_IMG_ID_PATTERN.matcher(html);
                    String rawSrc = null;
                    if (m1.find()) {
                        rawSrc = m1.group(1);
                    } else {
                        Matcher m2 = CYCLONIC_SAT_SRC_PATTERN.matcher(html);
                        if (m2.find()) {
                            rawSrc = m2.group(1);
                        }
                    }
                    if (rawSrc != null && !rawSrc.trim().isEmpty()) {
                        HttpUrl resolved = base.resolve(rawSrc.trim());
                        if (resolved != null) {
                            extractedUrl = resolved.toString();
                        }
                    }
                }
            } catch (Exception ignored) {}

            final String finalImgUrl = extractedUrl;
            mainHandler.post(() -> {
                if (!isAdded() || binding == null || warmWebViews.get(modelIndex) != webView) return;
                if (finalImgUrl != null && !finalImgUrl.isEmpty()) {
                    resolvedImageUrls.put(modelIndex, finalImgUrl);
                    opticalViewportModels.add(modelIndex);
                    loadDirectImageOpticalViewport(webView, finalImgUrl, "https://cyclonicwx.com/",
                            getString(R.string.kwb_model_sat_1), forceReload);
                } else {
                    webView.loadUrl(pageUrl);
                }
            });
        });
    }

    /**
     * Renders any direct radar/satellite image in a pure dark, zero-chrome optical viewport with:
     * - Full 10x native 2-finger pinch-zoom AND sharp button +/− optical scaling (resizes actual image layout width)
     * - Double-tap quick zoom toggle (1x <-> 2.5x)
     * - Clean long-press support for full-resolution image download
     */
    private void loadDirectImageOpticalViewport(@NonNull WebView webView,
                                                @NonNull String imageUrl,
                                                @NonNull String baseOrigin,
                                                @NonNull String title,
                                                boolean cacheBust) {
        String finalUrl = imageUrl;
        if (cacheBust) {
            finalUrl = imageUrl + (imageUrl.contains("?") ? "&" : "?") + "_t=" + System.currentTimeMillis();
        }
        String escapedUrl = finalUrl.replace("\"", "&quot;");
        String escapedTitle = title.replace("<", "&lt;").replace(">", "&gt;");
        String loadingSub = getString(R.string.kwb_models_loading_sub).replace("<", "&lt;").replace(">", "&gt;");
        String failedMsg = getString(R.string.kwb_models_error).replace("'", "\\'");

        String html = "<!DOCTYPE html><html><head>"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0, minimum-scale=1.0, maximum-scale=10.0, user-scalable=yes\"/>"
                + "<style>"
                + "html,body{margin:0;padding:0;width:100%;min-height:100%;background:#0B1220;color:#F8FAFC;font-family:sans-serif;-webkit-touch-callout:none;-webkit-user-select:none;user-select:none;}"
                + "#stage{min-width:100vw;min-height:100vh;display:flex;align-items:center;justify-content:center;box-sizing:border-box;padding:4px;}"
                + "#status{position:fixed;top:50%;left:50%;transform:translate(-50%,-50%);display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;min-width:196px;text-align:center;padding:20px 26px;border-radius:20px;background:rgba(15,23,42,0.94);border:1px solid rgba(56,189,248,0.28);box-shadow:0 12px 32px rgba(0,0,0,0.45);z-index:10;}"
                + ".kwb-spinner{width:38px;height:38px;border-radius:50%;border:3.5px solid rgba(56,189,248,0.22);border-top-color:#38BDF8;border-right-color:#7DD3FC;animation:kwbSpin 0.85s linear infinite;}"
                + ".kwb-title{font-size:13.5px;font-weight:700;color:#F8FAFC;letter-spacing:0.01em;}"
                + ".kwb-sub{font-size:11px;color:#94A3B8;}"
                + "@keyframes kwbSpin{0%{transform:rotate(0deg);}100%{transform:rotate(360deg);}}"
                + "img#sat{width:100vw;max-width:none;height:auto;display:block;opacity:0;transition:opacity 0.25s ease;image-rendering:auto;-webkit-touch-callout:none;}"
                + "img#sat.loaded{opacity:1;}"
                + "</style></head><body>"
                + "<div id=\"status\">"
                + "<div class=\"kwb-spinner\"></div>"
                + "<div class=\"kwb-title\">" + escapedTitle + "</div>"
                + "<div class=\"kwb-sub\">" + loadingSub + "</div>"
                + "</div>"
                + "<div id=\"stage\">"
                + "<img id=\"sat\" src=\"" + escapedUrl + "\" alt=\"" + escapedTitle + "\" "
                + "onload=\"document.getElementById('status').style.display='none';this.className='loaded';\" "
                + "onerror=\"document.getElementById('status').innerHTML='<div class=\\'kwb-title\\'>" + escapedTitle + "</div><div class=\\'kwb-sub\\'>" + failedMsg + "</div>';\" />"
                + "</div>"
                + "<script>"
                + "window.__kwbScale = 1.0;"
                + "window.__kwbApplyScale = function(nextScale) {"
                + "  var img = document.getElementById('sat');"
                + "  if (!img) return false;"
                + "  var prev = window.__kwbScale;"
                + "  var s = Math.max(1.0, Math.min(8.0, nextScale));"
                + "  window.__kwbScale = s;"
                + "  var cx = (window.scrollX + window.innerWidth / 2) / prev;"
                + "  var cy = (window.scrollY + window.innerHeight / 2) / prev;"
                + "  img.style.width = (s * 100) + 'vw';"
                + "  if (s <= 1.01) { window.scrollTo(0, 0); } else {"
                + "    window.scrollTo(Math.max(0, cx * s - window.innerWidth / 2), Math.max(0, cy * s - window.innerHeight / 2));"
                + "  }"
                + "  return true;"
                + "};"
                + "window.__kwbZoom = function(dir) {"
                + "  var factor = dir > 0 ? 1.45 : (1 / 1.45);"
                + "  return window.__kwbApplyScale(window.__kwbScale * factor);"
                + "};"
                + "var lastTap = 0;"
                + "document.getElementById('sat').addEventListener('touchend', function(e) {"
                + "  if (e.touches && e.touches.length > 0) return;"
                + "  var now = Date.now();"
                + "  if (now - lastTap < 280) {"
                + "    window.__kwbApplyScale(window.__kwbScale > 1.3 ? 1.0 : 2.5);"
                + "  }"
                + "  lastTap = now;"
                + "});"
                + "</script></body></html>";
        webView.loadDataWithBaseURL(baseOrigin, html, "text/html", "UTF-8", null);
    }

    /**
     * Fallback JS isolator for BAF Radar / CyclonicWX if the direct OkHttp HTML extractor didn't run:
     * finds the main radar/satellite <img> on the rendered page and replaces the cluttered portal chrome
     * with our clean dark optical viewport.
     */
    private void isolatePrimaryRadarImageInDom(@NonNull WebView webView, final int modelIndex) {
        String js = "(function(){"
                + "try{"
                + "  var imgs = Array.from(document.querySelectorAll('img'));"
                + "  var best = null; var bestScore = 0;"
                + "  imgs.forEach(function(im){"
                + "    var src = (im.currentSrc || im.src || '');"
                + "    if(!src || src.indexOf('data:')===0) return;"
                + "    var low = src.toLowerCase();"
                + "    if(low.indexOf('logo')>=0 || low.indexOf('icon')>=0 || low.indexOf('banner')>=0 || low.indexOf('mujib')>=0 || low.indexOf('flag')>=0) return;"
                + "    var w = im.naturalWidth || im.width || 0;"
                + "    var h = im.naturalHeight || im.height || 0;"
                + "    if(w < 200 || h < 150) return;"
                + "    var score = w * h;"
                + "    if(low.indexOf('radar')>=0 || low.indexOf('sat')>=0 || low.indexOf('mtr')>=0 || low.indexOf('ir')>=0) score *= 3;"
                + "    if(score > bestScore){ bestScore = score; best = src; }"
                + "  });"
                + "  return best || '';"
                + "}catch(e){ return ''; }"
                + "})();";
        webView.evaluateJavascript(js, value -> {
            if (!isAdded() || binding == null || value == null) return;
            String cleaned = value.trim();
            if (cleaned.startsWith("\"") && cleaned.endsWith("\"") && cleaned.length() >= 2) {
                cleaned = cleaned.substring(1, cleaned.length() - 1).replace("\\/", "/");
            }
            if ((cleaned.startsWith("http://") || cleaned.startsWith("https://"))
                    && warmWebViews.get(modelIndex) == webView
                    && modelIndex >= 0 && modelIndex < activeModels.size()) {
                WeatherModelItem item = activeModels.get(modelIndex);
                resolvedImageUrls.put(modelIndex, cleaned);
                opticalViewportModels.add(modelIndex);
                loadDirectImageOpticalViewport(webView, cleaned, item.baseOrigin,
                        item.resolveLabel(requireContext()), false);
            }
        });
    }

    /**
     * Strips clutter headers, footers, and cookie/promo banners on Weather.com Radar
     * so the interactive radar map dominates the viewport cleanly.
     */
    private void injectWeatherComCleanCss(@NonNull WebView webView) {
        String js = "(function(){"
                + "try{"
                + "  var style = document.getElementById('kwb-clean-css');"
                + "  if(!style){ style = document.createElement('style'); style.id='kwb-clean-css'; document.head.appendChild(style); }"
                + "  style.textContent = 'header, footer, nav, [class*=\"Header\"], [class*=\"Footer\"], [class*=\"ad-\"], [id*=\"ad-\"], [class*=\"Banner\"], [id*=\"sp_message_container\"] { display: none !important; }';"
                + "}catch(e){}"
                + "})();";
        webView.evaluateJavascript(js, null);
    }

    /**
     * Performs Zoom In or Zoom Out smoothly across BOTH optical image viewports and interactive map WebViews.
     */
    private void performZoom(boolean zoomIn) {
        WebView active = warmWebViews.get(activeModelIndex);
        if (active == null) return;

        if (opticalViewportModels.contains(activeModelIndex)) {
            String js = "window.__kwbZoom ? window.__kwbZoom(" + (zoomIn ? "1" : "-1") + ") : false;";
            active.evaluateJavascript(js, result -> {
                if (result == null || !"true".equals(result.trim())) {
                    if (zoomIn) active.zoomIn();
                    else active.zoomOut();
                }
            });
            return;
        }

        // For interactive web maps (Weather.com, Squall, XWeather, Nullschool), try built-in map zoom controls first
        String selectors = zoomIn
                ? "'.mapboxgl-ctrl-zoom-in, .leaflet-control-zoom-in, [aria-label*=\"Zoom in\" i], [title*=\"Zoom in\" i], #zoom-in, .zoom-in, button[data-testid*=\"zoom-in\" i]'"
                : "'.mapboxgl-ctrl-zoom-out, .leaflet-control-zoom-out, [aria-label*=\"Zoom out\" i], [title*=\"Zoom out\" i], #zoom-out, .zoom-out, button[data-testid*=\"zoom-out\" i]'";
        String js = "(function(){"
                + "try{"
                + "  var btn = document.querySelector(" + selectors + ");"
                + "  if(btn){ btn.click(); return 'clicked'; }"
                + "}catch(e){}"
                + "return 'fallback';"
                + "})();";
        active.evaluateJavascript(js, value -> {
            if (!isAdded() || warmWebViews.get(activeModelIndex) != active) return;
            if (value == null || !value.contains("clicked")) {
                if (zoomIn) active.zoomIn();
                else active.zoomOut();
            }
        });
    }

    /**
     * Prompts the user to download the current map/radar/satellite image to Gallery (Pictures/Kaktarua).
     * Uses the original full-resolution URL whenever available, or captures a crisp live snapshot
     * for WebGL/interactive map canvases.
     */
    private void promptSaveCurrentModelImage(@Nullable String hitImageUrl) {
        if (!isAdded() || binding == null || activeModelIndex < 0 || activeModelIndex >= activeModels.size()) return;
        final int modelIdx = activeModelIndex;
        final WeatherModelItem model = activeModels.get(modelIdx);
        String resolvedUrl = resolvedImageUrls.get(modelIdx);
        final String directUrl = (resolvedUrl != null && !resolvedUrl.isEmpty()) ? resolvedUrl : hitImageUrl;
        final boolean hasDirectUrl = (directUrl != null && !directUrl.isEmpty());

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.kwb_models_download_title)
                .setMessage(hasDirectUrl
                        ? R.string.kwb_models_download_msg_direct
                        : R.string.kwb_models_download_msg_snapshot)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.kwb_models_download_confirm, (dialog, which) -> {
                    if (hasDirectUrl) {
                        downloadOriginalImageToGallery(directUrl, "kaktarua_" + model.key);
                    } else {
                        saveWebViewSnapshotToGallery("kaktarua_" + model.key);
                    }
                })
                .show();
    }

    private void downloadOriginalImageToGallery(@NonNull final String imageUrl, @NonNull final String baseName) {
        if (!isAdded()) return;
        final Context appCtx = requireContext().getApplicationContext();
        Toast.makeText(appCtx, R.string.kwb_models_downloading, Toast.LENGTH_SHORT).show();

        IO_EXECUTOR.execute(() -> {
            boolean saved = false;
            Request req = new Request.Builder()
                    .url(imageUrl)
                    .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36")
                    .build();
            try (Response resp = HTTP_CLIENT.newCall(req).execute()) {
                if (resp.isSuccessful()) {
                    ResponseBody body = resp.body();
                    if (body != null) {
                        try (InputStream is = body.byteStream()) {
                            Bitmap bmp = BitmapFactory.decodeStream(is);
                            if (bmp != null) {
                                saved = CardExportHelper.saveBitmapToGallery(appCtx, bmp, baseName);
                                bmp.recycle();
                            }
                        }
                    }
                }
            } catch (Exception ignored) {}

            final boolean ok = saved;
            mainHandler.post(() -> {
                if (ok) {
                    Toast.makeText(appCtx, R.string.kwb_models_download_saved, Toast.LENGTH_LONG).show();
                } else {
                    // Fallback to viewport snapshot if remote server refused direct fetch
                    saveWebViewSnapshotToGallery(baseName);
                }
            });
        });
    }

    private void saveWebViewSnapshotToGallery(@NonNull final String baseName) {
        if (!isAdded() || binding == null) return;
        WebView active = warmWebViews.get(activeModelIndex);
        if (active == null || active.getWidth() <= 0 || active.getHeight() <= 0) {
            Toast.makeText(requireContext(), R.string.kwb_models_download_failed, Toast.LENGTH_SHORT).show();
            return;
        }
        final Context appCtx = requireContext().getApplicationContext();
        try {
            final Bitmap bitmap = Bitmap.createBitmap(active.getWidth(), active.getHeight(), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            active.draw(canvas);
            IO_EXECUTOR.execute(() -> {
                boolean saved = CardExportHelper.saveBitmapToGallery(appCtx, bitmap, baseName);
                bitmap.recycle();
                mainHandler.post(() -> Toast.makeText(
                        appCtx,
                        saved ? R.string.kwb_models_download_saved : R.string.kwb_models_download_failed,
                        Toast.LENGTH_LONG).show());
            });
        } catch (Exception e) {
            Toast.makeText(appCtx, R.string.kwb_models_download_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void reloadCurrentModel() {
        if (binding == null) return;
        selectModel(activeModelIndex, true);
    }

    private void setFullscreenMode(boolean fullscreen) {
        isFullscreen = fullscreen;
        if (binding == null) return;
        binding.layoutModelsTopBar.setVisibility(fullscreen ? View.GONE : View.VISIBLE);
        binding.layoutFullscreenControls.setVisibility(fullscreen ? View.VISIBLE : View.GONE);
    }

    private void showModelError() {
        if (binding == null || activeModelIndex < 0 || activeModelIndex >= activeModels.size()) return;
        binding.progressModelLoad.setVisibility(View.GONE);
        binding.cardModelLoading.setVisibility(View.GONE);
        binding.tvModelErrorTitle.setText(activeModels.get(activeModelIndex).resolveLabel(requireContext()));
        binding.cardModelError.setVisibility(View.VISIBLE);
    }

    private void openCurrentModelInBrowser() {
        if (!isAdded() || activeModelIndex < 0 || activeModelIndex >= activeModels.size()) return;
        launchInAppCustomTab(activeModels.get(activeModelIndex).url);
    }

    /**
     * Launches a URL inside an in-app Chrome Custom Tab (using standard Android Custom Tabs
     * intent extras) so heavy 3D WebGL maps like Live XWeather run at full 60fps in Chrome's
     * isolated multi-process GPU engine with zero chance of crashing Kaktarua, and Back
     * returns straight to the Map tab.
     */
    private void launchInAppCustomTab(@NonNull String url) {
        if (!isAdded()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            Bundle extras = new Bundle();
            extras.putBinder("android.support.customtabs.extra.SESSION", null);
            intent.putExtras(extras);
            intent.putExtra("android.support.customtabs.extra.TOOLBAR_COLOR", 0xFF0B1220);
            intent.putExtra("android.support.customtabs.extra.SECONDARY_TOOLBAR_COLOR", 0xFF0F172A);
            intent.putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1);
            intent.putExtra("android.support.customtabs.extra.ENABLE_URLBAR_HIDING", true);
            intent.putExtra("androidx.browser.customtabs.extra.COLOR_SCHEME", 2); // DARK

            // Prefer Chrome Custom Tab directly (avoids Android 11+ resolveActivity package visibility filtering)
            intent.setPackage("com.android.chrome");
            try {
                startActivity(intent);
            } catch (android.content.ActivityNotFoundException noChrome) {
                intent.setPackage(null);
                startActivity(intent);
            }
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ex) {
                Toast.makeText(requireContext(), R.string.kwb_models_error, Toast.LENGTH_SHORT).show();
            }
        }
    }

    private void destroyWebViewSafely(@Nullable WebView wv) {
        if (wv == null) return;
        try {
            wv.stopLoading();
            wv.setWebChromeClient(null);
            wv.setWebViewClient(new WebViewClient());
            wv.destroy();
        } catch (Exception ignored) {}
    }

    private boolean isHeavyWebGlModel(int index) {
        if (index < 0 || index >= activeModels.size()) return false;
        ModelMode mode = activeModels.get(index).mode;
        return mode == ModelMode.INTERACTIVE_WEBVIEW || mode == ModelMode.WEATHER_COM_CLEAN;
    }

    @Override
    public void onHiddenChanged(boolean hidden) {
        super.onHiddenChanged(hidden);
        WebView active = warmWebViews.get(activeModelIndex);
        if (active == null) return;
        if (hidden) {
            active.onPause();
            if (isHeavyWebGlModel(activeModelIndex)) {
                active.pauseTimers();
            }
        } else {
            active.resumeTimers();
            active.onResume();
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (!isHidden()) {
            WebView active = warmWebViews.get(activeModelIndex);
            if (active != null) {
                active.resumeTimers();
                active.onResume();
            }
        }
    }

    @Override
    public void onPause() {
        WebView active = warmWebViews.get(activeModelIndex);
        if (active != null) {
            active.onPause();
        }
        super.onPause();
    }

    @Override
    public void onDestroyView() {
        CloudLiveConfigManager.removeListener(liveConfigListener);
        if (hideLoadingGuard != null) {
            mainHandler.removeCallbacks(hideLoadingGuard);
        }
        if (binding != null) {
            binding.webContainer.removeAllViews();
        }
        for (WebView wv : warmWebViews.values()) {
            destroyWebViewSafely(wv);
        }
        warmWebViews.clear();
        resolvedImageUrls.clear();
        opticalViewportModels.clear();
        erroredModels.clear();
        chipViews.clear();
        binding = null;
        super.onDestroyView();
    }
}
