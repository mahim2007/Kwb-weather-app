package com.example.ui.cards;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.ArrayAdapter;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;

import com.example.R;
import com.example.data.ai.AiQuotaManager;
import com.example.data.ai.KaktaruaAiClient;
import com.example.data.model.BangladeshDirectory;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.remote.BangladeshBatchWeatherClient;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivityWeatherCardStudioBinding;
import com.example.domain.CardSummaryGenerator;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.chip.Chip;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Weather Card Studio — Generates clean, studio-grade, social-media-ready weather cards
 * featuring Kaktarua WeatherBird branding:
 * 1. National Highest & Lowest Temperature District Cards (2 cards)
 * 2. District Search Card (any of 64 Bangladesh districts with detailed concise summary)
 * 3. Division Single-Card Overview (all districts' temperatures in 1 clean card)
 *
 * Every card supports 1-click save to Gallery (Pictures/Kaktarua) and social media sharing.
 */
public class WeatherCardStudioActivity extends AppCompatActivity {

    private ActivityWeatherCardStudioBinding binding;
    private PreferencesManager prefs;
    private WeatherRepository repository;

    private List<BangladeshDirectory.Place> allDistricts;
    private List<BangladeshDirectory.DivisionInfo> allDivisions;

    // Cached 64-district batch response so Division cards render instantly once Extremes load
    private BangladeshBatchWeatherClient.NationalExtremes cachedNational;

    // Active rendered bitmaps (safely recycled on replacement / destroy)
    private Bitmap highestBitmap;
    private Bitmap lowestBitmap;
    private Bitmap districtBitmap;
    private Bitmap divisionBitmap;

    private String highestFileTag = "kaktarua_highest";
    private String lowestFileTag = "kaktarua_lowest";
    private String districtFileTag = "kaktarua_district";
    private String divisionFileTag = "kaktarua_division";

    private boolean districtLoadedOnce = false;
    private boolean divisionLoadedOnce = false;
    private BangladeshDirectory.Place activeDistrictPlace;
    private WeatherSnapshot activeDistrictSnapshot;
    private String activeDistrictCustomSummary;
    private BangladeshDirectory.DivisionInfo activeDivisionInfo;
    private List<BangladeshBatchWeatherClient.DistrictWeatherData> activeDivisionDistricts;
    private WeatherCardRenderer.CardTempMode activeTempMode = WeatherCardRenderer.CardTempMode.LAST_24H;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityWeatherCardStudioBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        repository = WeatherRepository.getInstance(this);
        allDistricts = BangladeshDirectory.getAllDistricts();
        allDivisions = orderDivisionsForCards(BangladeshDirectory.getDivisions());

        binding.toolbarCards.setNavigationOnClickListener(v -> finish());

        setupModeFilter();
        setupTabs();
        setupExtremeActions();
        setupDistrictSearch();
        setupDivisionSearch();

        // Load National Highest & Lowest cards immediately on open
        loadNationalExtremes();
    }

    /**
     * Orders Division Weather Cards with Rangpur first (default), followed by Rajshahi, Dhaka,
     * and the remaining divisions for both 12-hour High-Low and Live Temperature modes.
     */
    private static List<BangladeshDirectory.DivisionInfo> orderDivisionsForCards(
            List<BangladeshDirectory.DivisionInfo> source) {
        if (source == null || source.isEmpty()) return new ArrayList<>();
        String[] preferredOrder = {
                "Rangpur", "Rajshahi", "Dhaka",
                "Chattogram", "Khulna", "Barishal", "Sylhet", "Mymensingh"
        };
        List<BangladeshDirectory.DivisionInfo> ordered = new ArrayList<>(source.size());
        for (String target : preferredOrder) {
            for (BangladeshDirectory.DivisionInfo div : source) {
                if (div != null && target.equalsIgnoreCase(div.nameEn) && !ordered.contains(div)) {
                    ordered.add(div);
                    break;
                }
            }
        }
        for (BangladeshDirectory.DivisionInfo div : source) {
            if (div != null && !ordered.contains(div)) {
                ordered.add(div);
            }
        }
        return ordered;
    }

    private void setupModeFilter() {
        binding.toggleCardsTempMode.check(R.id.btn_filter_24h);
        binding.toggleCardsTempMode.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) return;
            WeatherCardRenderer.CardTempMode nextMode = (checkedId == R.id.btn_filter_live)
                    ? WeatherCardRenderer.CardTempMode.LIVE_CURRENT
                    : WeatherCardRenderer.CardTempMode.LAST_24H;
            if (nextMode != activeTempMode) {
                activeTempMode = nextMode;
                rerenderAllVisibleCards();
            }
        });
    }

    private void rerenderAllVisibleCards() {
        if (cachedNational != null) {
            renderExtremesFromData(cachedNational);
        }
        if (activeDistrictPlace != null && activeDistrictSnapshot != null) {
            renderActiveDistrictCard();
        }
        if (activeDivisionInfo != null && activeDivisionDistricts != null && !activeDivisionDistricts.isEmpty()) {
            renderActiveDivisionCard();
        }
    }

    private void setupTabs() {
        binding.tabsCards.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                int pos = tab.getPosition();
                binding.sectionExtremes.setVisibility(pos == 0 ? View.VISIBLE : View.GONE);
                binding.sectionDistrict.setVisibility(pos == 1 ? View.VISIBLE : View.GONE);
                binding.sectionDivision.setVisibility(pos == 2 ? View.VISIBLE : View.GONE);

                if (pos == 1 && !districtLoadedOnce) {
                    districtLoadedOnce = true;
                    BangladeshDirectory.Place initial = findInitialDistrict();
                    loadDistrictCard(initial);
                } else if (pos == 2 && !divisionLoadedOnce) {
                    divisionLoadedOnce = true;
                    loadDivisionCard(allDivisions.get(0));
                }
            }

            @Override
            public void onTabUnselected(TabLayout.Tab tab) {}

            @Override
            public void onTabReselected(TabLayout.Tab tab) {}
        });
    }

    // =========================================================================
    // TAB 1: NATIONAL HIGHEST & LOWEST TEMPERATURE CARDS (2 CARDS)
    // =========================================================================

    private void setupExtremeActions() {
        binding.btnRetryExtremes.setOnClickListener(v -> loadNationalExtremes(true));
        binding.btnRefreshExtremes.setOnClickListener(v -> {
            cachedNational = null;
            loadNationalExtremes(true);
        });

        binding.btnSaveHighest.setOnClickListener(v -> saveCardToGallery(highestBitmap, highestFileTag));
        binding.btnShareHighest.setOnClickListener(v -> shareCard(highestBitmap, highestFileTag));

        binding.btnSaveLowest.setOnClickListener(v -> saveCardToGallery(lowestBitmap, lowestFileTag));
        binding.btnShareLowest.setOnClickListener(v -> shareCard(lowestBitmap, lowestFileTag));
    }

    private void loadNationalExtremes() {
        loadNationalExtremes(false);
    }

    private void loadNationalExtremes(boolean forceRefresh) {
        binding.layoutExtremesLoading.setVisibility(View.VISIBLE);
        binding.cardExtremesError.setVisibility(View.GONE);
        binding.layoutExtremesContent.setVisibility(View.GONE);

        BangladeshBatchWeatherClient.fetchAllBangladeshDistricts(
                forceRefresh,
                new BangladeshBatchWeatherClient.Callback<BangladeshBatchWeatherClient.NationalExtremes>() {
                    @Override
                    public void onSuccess(BangladeshBatchWeatherClient.NationalExtremes data) {
                        if (isFinishing() || isDestroyed()) return;
                        cachedNational = data;
                        binding.layoutExtremesLoading.setVisibility(View.GONE);
                        binding.layoutExtremesContent.setVisibility(View.VISIBLE);
                        renderExtremesFromData(data);
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.layoutExtremesLoading.setVisibility(View.GONE);
                        binding.cardExtremesError.setVisibility(View.VISIBLE);
                        binding.tvExtremesError.setText(message);
                    }
                }
        );
    }

    private void renderExtremesFromData(BangladeshBatchWeatherClient.NationalExtremes data) {
        boolean isBn = prefs.isBengali();
        boolean isLive = (activeTempMode == WeatherCardRenderer.CardTempMode.LIVE_CURRENT);

        binding.tvHighestSectionTitle.setText(isLive
                ? R.string.cards_highest_section_live
                : R.string.cards_highest_section_24h);
        binding.tvLowestSectionTitle.setText(isLive
                ? R.string.cards_lowest_section_live
                : R.string.cards_lowest_section_24h);

        BangladeshBatchWeatherClient.DistrictWeatherData highTarget = isLive
                ? data.highestLiveDistrict : data.highestDistrict;
        BangladeshBatchWeatherClient.DistrictWeatherData lowTarget = isLive
                ? data.lowestLiveDistrict : data.lowestDistrict;

        String modeTag = isLive ? "live" : "12h";

        String highSummary = CardSummaryGenerator.fromDistrictData(highTarget, true, isLive, isBn);
        Bitmap newHigh = WeatherCardRenderer.renderExtremeCard(
                WeatherCardStudioActivity.this, highTarget, true, activeTempMode, highSummary, prefs);
        replaceHighestBitmap(newHigh);
        highestFileTag = "kaktarua_max_" + modeTag + "_" + highTarget.place.nameEn;

        String lowSummary = CardSummaryGenerator.fromDistrictData(lowTarget, false, isLive, isBn);
        Bitmap newLow = WeatherCardRenderer.renderExtremeCard(
                WeatherCardStudioActivity.this, lowTarget, false, activeTempMode, lowSummary, prefs);
        replaceLowestBitmap(newLow);
        lowestFileTag = "kaktarua_min_" + modeTag + "_" + lowTarget.place.nameEn;
    }

    // =========================================================================
    // TAB 2: DISTRICT SEARCH CARD (ALL 64 DISTRICTS)
    // =========================================================================

    private void setupDistrictSearch() {
        boolean isBn = prefs.isBengali();
        List<String> labels = new ArrayList<>();
        for (BangladeshDirectory.Place p : allDistricts) {
            labels.add(p.nameBn + " (" + p.nameEn + ")");
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_dropdown_item_1line, labels);
        binding.actvDistrictSearch.setAdapter(adapter);

        binding.actvDistrictSearch.setOnItemClickListener((parent, view, position, id) -> {
            String selectedLabel = (String) parent.getItemAtPosition(position);
            BangladeshDirectory.Place matched = matchDistrictByText(selectedLabel);
            if (matched != null) {
                hideKeyboard(binding.actvDistrictSearch);
                loadDistrictCard(matched);
            }
        });

        binding.actvDistrictSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                BangladeshDirectory.Place matched = matchDistrictByText(v.getText().toString());
                if (matched != null) {
                    hideKeyboard(v);
                    loadDistrictCard(matched);
                } else {
                    Toast.makeText(this, isBn ? "জেলা খুঁজে পাওয়া যায়নি" : "District not found", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            return false;
        });

        // Rangpur Division's 8 districts as quick-pick suggestion chips (users can still search all 64 districts)
        String[] quickKeys = {"Rangpur", "Dinajpur", "Thakurgaon", "Panchagarh", "Nilphamari", "Lalmonirhat", "Kurigram", "Gaibandha"};
        for (String key : quickKeys) {
            BangladeshDirectory.Place place = matchDistrictByText(key);
            if (place == null) continue;
            Chip chip = new Chip(this);
            chip.setText(place.getDisplayName(isBn));
            chip.setCheckable(false);
            chip.setOnClickListener(v -> {
                binding.actvDistrictSearch.setText(place.getDisplayName(isBn), false);
                hideKeyboard(binding.actvDistrictSearch);
                loadDistrictCard(place);
            });
            binding.chipGroupQuickDistricts.addView(chip);
        }

        binding.btnAiSummaryDistrict.setOnClickListener(v -> enhanceDistrictSummaryWithAi());
        binding.btnSaveDistrict.setOnClickListener(v -> saveCardToGallery(districtBitmap, districtFileTag));
        binding.btnShareDistrict.setOnClickListener(v -> shareCard(districtBitmap, districtFileTag));
    }

    private BangladeshDirectory.Place findInitialDistrict() {
        String activeName = prefs.getActiveLocationName();
        BangladeshDirectory.Place matched = matchDistrictByText(activeName);
        if (matched != null) return matched;

        com.example.util.BangladeshDistrictNormalizer.NormalizedLocation norm =
                com.example.util.BangladeshDistrictNormalizer.resolve(
                        activeName, prefs.getActiveLocationAdmin(), prefs.getActiveLat(), prefs.getActiveLon());
        if (norm.knownDistrict) {
            BangladeshDirectory.Place canonicalMatch = matchDistrictByText(norm.districtEn);
            if (canonicalMatch != null) return canonicalMatch;
        }
        BangladeshDirectory.Place rangpur = matchDistrictByText("Rangpur");
        return rangpur != null ? rangpur : allDistricts.get(0);
    }

    private BangladeshDirectory.Place matchDistrictByText(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String q = text.trim().toLowerCase(Locale.ROOT);
        for (BangladeshDirectory.Place p : allDistricts) {
            String combined = (p.nameBn + " (" + p.nameEn + ")").toLowerCase(Locale.ROOT);
            if (combined.equals(q) || p.nameEn.equalsIgnoreCase(q) || p.nameBn.equals(text.trim())) {
                return p;
            }
        }
        for (BangladeshDirectory.Place p : allDistricts) {
            if (p.nameEn.toLowerCase(Locale.ROOT).contains(q) || p.nameBn.contains(text.trim())) {
                return p;
            }
        }
        return null;
    }

    private void loadDistrictCard(BangladeshDirectory.Place place) {
        binding.layoutDistrictLoading.setVisibility(View.VISIBLE);
        binding.tvDistrictError.setVisibility(View.GONE);
        binding.layoutDistrictResult.setVisibility(View.GONE);

        boolean isBn = prefs.isBengali();
        repository.loadWeather(
                place.getDisplayName(isBn),
                !place.districtEn.isEmpty() ? place.districtEn : place.nameEn,
                "Bangladesh",
                place.lat,
                place.lon,
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot snapshot) {
                        if (isFinishing() || isDestroyed()) return;
                        activeDistrictPlace = place;
                        activeDistrictSnapshot = snapshot;
                        activeDistrictCustomSummary = null;
                        binding.layoutDistrictLoading.setVisibility(View.GONE);
                        binding.layoutDistrictResult.setVisibility(View.VISIBLE);
                        renderActiveDistrictCard();
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.layoutDistrictLoading.setVisibility(View.GONE);
                        binding.tvDistrictError.setVisibility(View.VISIBLE);
                        binding.tvDistrictError.setText(message);
                    }
                }
        );
    }

    private BangladeshBatchWeatherClient.DistrictWeatherData findCachedBatchDistrict(BangladeshDirectory.Place place) {
        if (place == null || cachedNational == null || cachedNational.allDistricts == null) return null;
        for (BangladeshBatchWeatherClient.DistrictWeatherData d : cachedNational.allDistricts) {
            if (d.place.nameEn.equalsIgnoreCase(place.nameEn)) {
                return d;
            }
        }
        return null;
    }

    private void renderActiveDistrictCard() {
        if (activeDistrictPlace == null || activeDistrictSnapshot == null) return;
        boolean isBn = prefs.isBengali();
        String summary = (activeDistrictCustomSummary != null && !activeDistrictCustomSummary.isEmpty())
                ? activeDistrictCustomSummary
                : CardSummaryGenerator.fromSnapshot(activeDistrictSnapshot, isBn);
        BangladeshBatchWeatherClient.DistrictWeatherData batchData = findCachedBatchDistrict(activeDistrictPlace);
        Bitmap bmp = WeatherCardRenderer.renderDistrictCard(
                WeatherCardStudioActivity.this, activeDistrictPlace, activeDistrictSnapshot,
                batchData, activeTempMode, summary, prefs);
        replaceDistrictBitmap(bmp);
        String modeTag = activeTempMode == WeatherCardRenderer.CardTempMode.LIVE_CURRENT ? "live" : "12h";
        districtFileTag = "kaktarua_" + modeTag + "_" + activeDistrictPlace.nameEn;
    }

    private void enhanceDistrictSummaryWithAi() {
        if (activeDistrictPlace == null || activeDistrictSnapshot == null) return;
        boolean isBn = prefs.isBengali();
        BangladeshDirectory.Place targetPlace = activeDistrictPlace;
        WeatherSnapshot targetSnap = activeDistrictSnapshot;

        String cacheKey = AiQuotaManager.buildCardCacheKey(targetPlace.nameEn, isBn);
        String cachedSummary = AiQuotaManager.getCachedSummary(this, cacheKey);
        if (cachedSummary != null) {
            activeDistrictCustomSummary = cachedSummary;
            renderActiveDistrictCard();
            Toast.makeText(WeatherCardStudioActivity.this, R.string.ai_cached_card_toast, Toast.LENGTH_SHORT).show();
            return;
        }

        binding.btnAiSummaryDistrict.setEnabled(false);
        binding.btnAiSummaryDistrict.setText(R.string.ai_card_enhancing);

        String sysPrompt = isBn
                ? "আপনি কাকতাড়ুয়া ওয়েদারবার্ডের আবহাওয়া সংবাদ কার্ড লেখক। নিচের লাইভ তথ্যের ভিত্তিতে সোশ্যাল মিডিয়া আবহাওয়া কার্ডের জন্য ২টি প্রিমিয়াম, ঝরঝরে বাংলা বাক্যে (সর্বোচ্চ ৩২ শব্দ) আজকের সারসংক্ষেপ লিখুন — বৃষ্টি, কুয়াশার সময়, রোদ ও তাপমাত্রার অনুভূতি উল্লেখ করে। কোনো শিরোনাম, বুলেট বা ইমোজি দেবেন না।\n\n"
                + KaktaruaAiClient.formatSnapshotContext(targetSnap, targetPlace.nameBn)
                : "You write editorial summaries for Kaktarua WeatherBird social cards. Write 2 crisp newsroom-style sentences (max 35 words total) covering rain chance, fog duration if any, sunshine, and comfort strictly from this live data. No bullet points, headers, or emojis.\n\n"
                + KaktaruaAiClient.formatSnapshotContext(targetSnap, targetPlace.nameEn);

        String userPrompt = isBn
                ? targetPlace.nameBn + " জেলার আজকের আবহাওয়া কার্ডের সারসংক্ষেপ লিখুন।"
                : "Write today's weather card summary for " + targetPlace.nameEn + " district.";

        KaktaruaAiClient.generateGroundedStream(this, sysPrompt, userPrompt, isBn, new KaktaruaAiClient.StreamCallback() {
            @Override
            public void onChunk(String partialFullText) {}

            @Override
            public void onComplete(String fullText) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnAiSummaryDistrict.setEnabled(true);
                binding.btnAiSummaryDistrict.setText(R.string.ai_card_enhance_btn);
                String cleaned = fullText.replace("\n", " ").replaceAll("\\*+", "").trim();
                AiQuotaManager.putCachedSummary(WeatherCardStudioActivity.this, cacheKey, cleaned);
                activeDistrictCustomSummary = cleaned;
                renderActiveDistrictCard();
                Toast.makeText(WeatherCardStudioActivity.this,
                        isBn ? "AI স্মার্ট সারসংক্ষেপ কার্ডে যুক্ত হয়েছে" : "Card updated with AI summary",
                        Toast.LENGTH_SHORT).show();
            }

            @Override
            public void onError(String userMessage) {
                if (isFinishing() || isDestroyed()) return;
                binding.btnAiSummaryDistrict.setEnabled(true);
                binding.btnAiSummaryDistrict.setText(R.string.ai_card_enhance_btn);
                Toast.makeText(WeatherCardStudioActivity.this, userMessage, Toast.LENGTH_LONG).show();
            }
        });
    }

    // =========================================================================
    // TAB 3: DIVISION SINGLE CARD (ONLY ALL DISTRICTS' TEMPERATURES)
    // =========================================================================

    private void setupDivisionSearch() {
        boolean isBn = prefs.isBengali();
        List<String> divLabels = new ArrayList<>();
        for (BangladeshDirectory.DivisionInfo d : allDivisions) {
            divLabels.add(d.nameBn + " বিভাগ (" + d.nameEn + ")");
        }

        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                this, android.R.layout.simple_dropdown_item_1line, divLabels);
        binding.actvDivisionSearch.setAdapter(adapter);

        binding.actvDivisionSearch.setOnItemClickListener((parent, view, position, id) -> {
            String selected = (String) parent.getItemAtPosition(position);
            BangladeshDirectory.DivisionInfo matched = matchDivisionByText(selected);
            if (matched != null) {
                hideKeyboard(binding.actvDivisionSearch);
                selectDivisionChip(matched.nameEn);
                loadDivisionCard(matched);
            }
        });

        binding.actvDivisionSearch.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                BangladeshDirectory.DivisionInfo matched = matchDivisionByText(v.getText().toString());
                if (matched != null) {
                    hideKeyboard(v);
                    selectDivisionChip(matched.nameEn);
                    loadDivisionCard(matched);
                } else {
                    Toast.makeText(this, isBn ? "বিভাগ খুঁজে পাওয়া যায়নি" : "Division not found", Toast.LENGTH_SHORT).show();
                }
                return true;
            }
            return false;
        });

        // 8 Division chips
        for (int i = 0; i < allDivisions.size(); i++) {
            BangladeshDirectory.DivisionInfo div = allDivisions.get(i);
            Chip chip = new Chip(this);
            chip.setText(isBn ? div.nameBn : div.nameEn);
            chip.setTag(div.nameEn);
            chip.setCheckable(true);
            if (i == 0) chip.setChecked(true);
            chip.setOnClickListener(v -> {
                binding.actvDivisionSearch.setText(isBn ? div.nameBn + " বিভাগ" : div.nameEn, false);
                hideKeyboard(binding.actvDivisionSearch);
                loadDivisionCard(div);
            });
            binding.chipGroupDivisions.addView(chip);
        }

        binding.btnSaveDivision.setOnClickListener(v -> saveCardToGallery(divisionBitmap, divisionFileTag));
        binding.btnShareDivision.setOnClickListener(v -> shareCard(divisionBitmap, divisionFileTag));
    }

    private void selectDivisionChip(String divisionEn) {
        int count = binding.chipGroupDivisions.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = binding.chipGroupDivisions.getChildAt(i);
            if (child instanceof Chip && divisionEn.equalsIgnoreCase(String.valueOf(child.getTag()))) {
                ((Chip) child).setChecked(true);
                break;
            }
        }
    }

    private BangladeshDirectory.DivisionInfo matchDivisionByText(String text) {
        if (text == null || text.trim().isEmpty()) return null;
        String q = text.trim().toLowerCase(Locale.ROOT);
        for (BangladeshDirectory.DivisionInfo d : allDivisions) {
            if (d.nameEn.equalsIgnoreCase(q)
                    || q.contains(d.nameEn.toLowerCase(Locale.ROOT))
                    || text.contains(d.nameBn)) {
                return d;
            }
        }
        return null;
    }

    private void loadDivisionCard(BangladeshDirectory.DivisionInfo division) {
        binding.tvDivisionError.setVisibility(View.GONE);
        activeDivisionInfo = division;

        // Reuse already-fetched live 64-district cache if available for instant rendering!
        if (cachedNational != null && cachedNational.allDistricts != null && !cachedNational.allDistricts.isEmpty()) {
            List<BangladeshBatchWeatherClient.DistrictWeatherData> filtered = new ArrayList<>();
            for (BangladeshBatchWeatherClient.DistrictWeatherData d : cachedNational.allDistricts) {
                if (d.place.divisionEn.equalsIgnoreCase(division.nameEn)) {
                    filtered.add(d);
                }
            }
            if (!filtered.isEmpty()) {
                activeDivisionDistricts = filtered;
                binding.layoutDivisionLoading.setVisibility(View.GONE);
                binding.layoutDivisionResult.setVisibility(View.VISIBLE);
                renderActiveDivisionCard();
                return;
            }
        }

        binding.layoutDivisionLoading.setVisibility(View.VISIBLE);
        binding.layoutDivisionResult.setVisibility(View.GONE);

        BangladeshBatchWeatherClient.fetchDivisionDistricts(
                division.nameEn,
                new BangladeshBatchWeatherClient.Callback<List<BangladeshBatchWeatherClient.DistrictWeatherData>>() {
                    @Override
                    public void onSuccess(List<BangladeshBatchWeatherClient.DistrictWeatherData> data) {
                        if (isFinishing() || isDestroyed()) return;
                        activeDivisionDistricts = data;
                        binding.layoutDivisionLoading.setVisibility(View.GONE);
                        binding.layoutDivisionResult.setVisibility(View.VISIBLE);
                        renderActiveDivisionCard();
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        binding.layoutDivisionLoading.setVisibility(View.GONE);
                        binding.tvDivisionError.setVisibility(View.VISIBLE);
                        binding.tvDivisionError.setText(message);
                    }
                }
        );
    }

    private void renderActiveDivisionCard() {
        if (activeDivisionInfo == null || activeDivisionDistricts == null || activeDivisionDistricts.isEmpty()) return;
        Bitmap bmp = WeatherCardRenderer.renderDivisionCard(
                WeatherCardStudioActivity.this, activeDivisionInfo, activeDivisionDistricts, activeTempMode, prefs);
        replaceDivisionBitmap(bmp);
        String modeTag = activeTempMode == WeatherCardRenderer.CardTempMode.LIVE_CURRENT ? "live" : "12h";
        divisionFileTag = "kaktarua_division_" + modeTag + "_" + activeDivisionInfo.nameEn;
    }

    // =========================================================================
    // 1-CLICK GALLERY SAVE & SOCIAL MEDIA SHARE HELPERS
    // =========================================================================

    private void saveCardToGallery(Bitmap bitmap, String tag) {
        if (bitmap == null) return;
        boolean ok = CardExportHelper.saveBitmapToGallery(this, bitmap, tag);
        Toast.makeText(
                this,
                ok ? R.string.cards_saved_gallery : R.string.cards_save_failed,
                Toast.LENGTH_SHORT
        ).show();
    }

    private void shareCard(Bitmap bitmap, String tag) {
        if (bitmap == null) return;
        String caption = prefs.isBengali()
                ? "আজকের আবহাওয়া আপডেট • কাকতাড়ুয়া ওয়েদারবার্ড\nঅ্যাপ ডাউনলোড: https://kwb.pro.bd\nকাকতাড়ুয়া ওয়েদারবার্ড ওয়েবসাইট: https://kaktarua.org"
                : "Today's Weather Update • Kaktarua WeatherBird\nApp Download: https://kwb.pro.bd\nKaktarua WeatherBird Website: https://kaktarua.org";
        boolean ok = CardExportHelper.shareBitmap(this, bitmap, tag, caption);
        if (!ok) {
            Toast.makeText(this, R.string.cards_share_failed, Toast.LENGTH_SHORT).show();
        }
    }

    private void hideKeyboard(View v) {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    private void replaceHighestBitmap(Bitmap bmp) {
        binding.imgCardHighest.setImageBitmap(bmp);
        if (highestBitmap != null && !highestBitmap.isRecycled()) highestBitmap.recycle();
        highestBitmap = bmp;
    }

    private void replaceLowestBitmap(Bitmap bmp) {
        binding.imgCardLowest.setImageBitmap(bmp);
        if (lowestBitmap != null && !lowestBitmap.isRecycled()) lowestBitmap.recycle();
        lowestBitmap = bmp;
    }

    private void replaceDistrictBitmap(Bitmap bmp) {
        binding.imgCardDistrict.setImageBitmap(bmp);
        if (districtBitmap != null && !districtBitmap.isRecycled()) districtBitmap.recycle();
        districtBitmap = bmp;
    }

    private void replaceDivisionBitmap(Bitmap bmp) {
        binding.imgCardDivision.setImageBitmap(bmp);
        if (divisionBitmap != null && !divisionBitmap.isRecycled()) divisionBitmap.recycle();
        divisionBitmap = bmp;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (highestBitmap != null && !highestBitmap.isRecycled()) highestBitmap.recycle();
        if (lowestBitmap != null && !lowestBitmap.isRecycled()) lowestBitmap.recycle();
        if (districtBitmap != null && !districtBitmap.isRecycled()) districtBitmap.recycle();
        if (divisionBitmap != null && !divisionBitmap.isRecycled()) divisionBitmap.recycle();
    }
}
