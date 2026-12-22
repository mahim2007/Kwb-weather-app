package com.example.ui.special;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.R;
import com.example.data.ai.AiQuotaManager;
import com.example.data.ai.MeghdootAiClient;
import com.example.data.model.WeatherSnapshot;
import com.example.data.prefs.PreferencesManager;
import com.example.data.repository.WeatherRepository;
import com.example.databinding.ActivitySeedNurseryBinding;
import com.example.domain.MarkdownFormatter;
import com.example.domain.WeatherFormatter;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.bottomsheet.BottomSheetDialog;
import com.google.android.material.button.MaterialButton;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * WeatherBird Seed & Nursery Store (বীজ ও নার্সারি স্টোর).
 * Combines curated Bangladesh vegetable seeds, grafted fruit saplings, and rooftop/flower nursery plants
 * with live Open-Meteo planting suitability matching, Gemini AI planting guidance, and a persistent
 * Nursery Bag & Order Slip (Copy / Share / Call helpline).
 */
public class SeedNurseryActivity extends AppCompatActivity {

    private static final String PREF_BAG = "meghdoot_seed_nursery_bag";
    private static final String KEY_BAG_JSON = "bag_items_v1";
    private static final String HELPLINE_TEL = "tel:+8801555115577";

    private static final String CAT_ALL = "all";
    private static final String CAT_BEST = "best";
    private static final String CAT_SEEDS = "seeds";
    private static final String CAT_SAPLINGS = "saplings";
    private static final String CAT_ROOFTOP = "rooftop";

    private ActivitySeedNurseryBinding binding;
    private WeatherRepository repository;
    private PreferencesManager prefs;
    private WeatherSnapshot currentSnapshot;

    private final List<NurseryItem> allCatalog = new ArrayList<>();
    private final Map<String, Integer> bagQuantities = new LinkedHashMap<>();
    private CatalogAdapter adapter;

    private String selectedCategory = CAT_ALL;
    private String searchQuery = "";

    private static final class NurseryItem {
        final String id;
        final String category;
        final String nameEn;
        final String nameBn;
        final String unitEn;
        final String unitBn;
        final String metaEn;
        final String metaBn;
        final String careEn;
        final String careBn;
        final int priceBdt;
        final double minIdealTemp;
        final double maxIdealTemp;
        final boolean toleratesHeavyRain;

        NurseryItem(String id, String category, String nameEn, String nameBn,
                    String unitEn, String unitBn, String metaEn, String metaBn,
                    String careEn, String careBn, int priceBdt,
                    double minIdealTemp, double maxIdealTemp, boolean toleratesHeavyRain) {
            this.id = id;
            this.category = category;
            this.nameEn = nameEn;
            this.nameBn = nameBn;
            this.unitEn = unitEn;
            this.unitBn = unitBn;
            this.metaEn = metaEn;
            this.metaBn = metaBn;
            this.careEn = careEn;
            this.careBn = careBn;
            this.priceBdt = priceBdt;
            this.minIdealTemp = minIdealTemp;
            this.maxIdealTemp = maxIdealTemp;
            this.toleratesHeavyRain = toleratesHeavyRain;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySeedNurseryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        repository = WeatherRepository.getInstance(this);
        prefs = new PreferencesManager(this);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        buildCatalog();
        loadBagFromPrefs();

        adapter = new CatalogAdapter();
        binding.rvSeedCatalog.setLayoutManager(new LinearLayoutManager(this));
        binding.rvSeedCatalog.setAdapter(adapter);

        setupSearchAndFilters();
        binding.btnAskNurseryAi.setOnClickListener(v -> askNurseryAiAdvisor());
        binding.btnOpenBag.setOnClickListener(v -> openBagBottomSheet());

        updateFilteredCatalog();
        updateBagBar();
        loadLiveWeather();
    }

    private void buildCatalog() {
        allCatalog.clear();
        // Seeds (Vegetable & Crop Seeds)
        allCatalog.add(new NurseryItem(
                "seed_tomato_bari", CAT_SEEDS,
                "BARI Hybrid Tomato Seed", "বারি হাইব্রিড টমেটো বীজ",
                "packet (50 seeds)", "প্যাকেট (৫০ বীজ)",
                "Germination 6–8 days • Pot or Field", "অঙ্কুরোদগম ৬–৮ দিন • টব বা জমি",
                "Thrives in cool-mild sunshine; avoid waterlogging at root collar.",
                "হালকা রোদ ও সহনীয় তাপমাত্রায় ভালো হয়; গোড়ায় পানি জমতে দেবেন না।",
                45, 14.0, 29.0, false));

        allCatalog.add(new NurseryItem(
                "seed_lalshak", CAT_SEEDS,
                "BARI Lal Shak (Red Amaranth)", "বারি লালশাক বীজ (উচ্চ ফলনশীল)",
                "packet (20g)", "প্যাকেট (২০ গ্রাম)",
                "Harvest in 25–30 days • Rooftop friendly", "সংগ্রহ ২৫–৩০ দিনে • ছাদবাগান উপযোগী",
                "Fast-growing all-season leafy green; light daily watering.",
                "দ্রুত বর্ধনশীল বারোমাসি শাক; হালকা নিয়মিত সেচে ভালো ফলন।",
                35, 16.0, 36.0, true));

        allCatalog.add(new NurseryItem(
                "seed_chili_bindu", CAT_SEEDS,
                "Bindu & Bogura Chili Seed", "বিন্দু ও বগুড়া মরিচ বীজ",
                "packet (60 seeds)", "প্যাকেট (৬০ বীজ)",
                "Germination 8–10 days • Full Sun", "অঙ্কুরোদগম ৮–১০ দিন • পূর্ণ রোদ",
                "Needs well-drained loamy soil and 5+ hours of direct sunlight.",
                "সুনিষ্কাশিত দোআঁশ মাটি ও প্রতিদিন ৫+ ঘণ্টা রোদ প্রয়োজন।",
                40, 18.0, 34.0, false));

        allCatalog.add(new NurseryItem(
                "seed_coriander", CAT_SEEDS,
                "Aromatic Deshi Coriander Seed", "সুগন্ধি দেশি ধনেপাতা বীজ",
                "packet (25g)", "প্যাকেট (২৫ গ্রাম)",
                "Germination 7–10 days • Cool-Mild", "অঙ্কুরোদগম ৭–১০ দিন • ঠান্ডা-মাঝারি",
                "Soak crushed seeds 12h before sowing for rapid germination.",
                "বপনের আগে বীজ ১২ ঘণ্টা ভিজিয়ে রাখলে দ্রুত চারা গজায়।",
                30, 10.0, 27.0, false));

        allCatalog.add(new NurseryItem(
                "seed_pumpkin_sweet", CAT_SEEDS,
                "Sweet Bottle Gourd (Lau) Seed", "মিষ্টি লাউ বীজ (উন্নত জাত)",
                "packet (20 seeds)", "প্যাকেট (২০ বীজ)",
                "Trellis / Macha crop • 55–65 days", "মাচা ফসল • ৫৫–৬৫ দিনে ফলন",
                "Ideal for winter & spring trellises; feed organic compost.",
                "শীত ও বসন্তের মাচার জন্য দারুণ; জৈব সার দিলে দ্রুত বাড়ে।",
                50, 14.0, 31.0, true));

        // Grafted Fruit Saplings (ফলদ কলম চারা)
        allCatalog.add(new NurseryItem(
                "sapling_haribhanga", CAT_SAPLINGS,
                "Haribhanga Mango Grafted Sapling", "হাড়িভাঙ্গা আম কলম চারা",
                "2.5 ft poly-bag sapling", "২.৫ ফুট পলিব্যাগ চারা",
                "Fruits in 1.5–2 years • Drum or Yard", "ফলন ১.৫–২ বছরে • ড্রাম বা উঠান",
                "Bangladesh's prized fiberless mango; plant in sunny open space.",
                "বাংলাদেশের সেরা আঁশবিহীন আম; পর্যাপ্ত রোদযুক্ত স্থানে রোপণ করুন।",
                220, 16.0, 36.0, true));

        allCatalog.add(new NurseryItem(
                "sapling_baromasi_lemon", CAT_SAPLINGS,
                "Baromasi Seedless Lemon Sapling", "বারোমাসি সিডলেস কাগজি লেবু চারা",
                "2 ft grafted sapling", "২ ফুট কলম চারা",
                "Year-round fruiting • Ideal for Drums", "সারা বছর ফলন • ছাদবাগান ড্রামের সেরা",
                "Very hardy citrus; blooms repeatedly with light organic potash.",
                "সহজেই ছাদে ড্রামে হয়; জৈব সার ও পর্যাপ্ত রোদে সারা বছর ফল দেয়।",
                140, 14.0, 35.0, true));

        allCatalog.add(new NurseryItem(
                "sapling_thai_guava", CAT_SAPLINGS,
                "Thai-7 Sweet Guava Sapling", "থাই-৭ মিষ্টি পেয়ারা কলম চারা",
                "2.5 ft grafted sapling", "২.৫ ফুট কলম চারা",
                "Fruits in 8–10 months • High yield", "ফলন ৮–১০ মাসে • উচ্চ ফলনশীল",
                "Crispy large fruits; prune tips lightly after harvest.",
                "বড় ও কচকচে মিষ্টি ফল; ফলের পর হালকা ডাল ছাঁটাই করলে ঝোপালো হয়।",
                160, 15.0, 36.0, true));

        allCatalog.add(new NurseryItem(
                "sapling_malta_bari1", CAT_SAPLINGS,
                "BARI-1 Sweet Malta Sapling", "বারি-১ মিষ্টি মাল্টা কলম চারা",
                "2.5 ft grafted sapling", "২.৫ ফুট কলম চারা",
                "Sweet green-skin citrus • Backyard/Roof", "মিষ্টি দেশি মাল্টা • ছাদ ও বাগান",
                "Well-adapted to Bangladesh climate; avoid stagnant water.",
                "বাংলাদেশের আবহাওয়ায় দারুণ উপযোগী; টবে পানি নিষ্কাশন নিশ্চিত করুন।",
                200, 14.0, 34.0, false));

        allCatalog.add(new NurseryItem(
                "sapling_dragon_red", CAT_SAPLINGS,
                "Red Velvet Dragon Fruit Cutting", "রেড ভেলভেট ড্রাগন ফল চারা",
                "rooted cutting (1.5 ft)", "শিকড়যুক্ত চারা (১.৫ ফুট)",
                "Low-water cactus • Rooftop favorite", "কম পানিতে হয় • ছাদবাগানের জনপ্রিয়",
                "Loves bright sun and sandy-loam mix; needs sturdy pillar support.",
                "পূর্ণ রোদ ও বেলে-দোআঁশ মাটি পছন্দ করে; খুঁটি সাপোর্ট দিন।",
                130, 18.0, 38.0, false));

        // Rooftop, Flowers & Herbs (ছাদবাগান, ফুল ও ভেষজ)
        allCatalog.add(new NurseryItem(
                "roof_rose_grafted", CAT_ROOFTOP,
                "Hybrid Kashmiri Rose Plant", "হাইব্রিড কাশ্মীরি গোলাপ চারা",
                "flowering pot plant", "ফুলসহ টব চারা",
                "Heavy winter-spring bloom • Full Sun", "শীত-বসন্তে প্রচুর ফুল • পূর্ণ রোদ",
                "Morning watering at base; feed vermicompost every 20 days.",
                "সকালে গোড়ায় পানি দিন; প্রতি ২০ দিনে ভার্মিকম্পোস্ট প্রয়োগ করুন।",
                120, 11.0, 29.0, false));

        allCatalog.add(new NurseryItem(
                "roof_bougainvillea", CAT_ROOFTOP,
                "Multi-Color Bougainvillea", "মাল্টিকালার বাগানবিলাস চারা",
                "2 ft bush plant", "২ ফুট ঝোপালো চারা",
                "Drought-hardy • Balcony & Rooftop", "খরা-সহনশীল • বারান্দা ও ছাদ",
                "Blooms profusely in bright sunshine with minimal watering.",
                "কড়া রোদ ও কম পানিতেই সারা ছাদ রঙে ভরে দেয়।",
                150, 16.0, 39.0, false));

        allCatalog.add(new NurseryItem(
                "roof_tulsi_mint", CAT_ROOFTOP,
                "Krishna Tulsi & Mint Combo", "কৃষ্ণ তুলসী ও পুদিনা কম্বো চারা",
                "2 healthy pot plants", "২টি সুস্থ চারা (কম্বো)",
                "Medicinal & culinary • Semi-shade OK", "ভেষজ ও রান্নায় • হালকা ছায়াতেও হয়",
                "Easy balcony herbs; pinch flower spikes to keep leaves lush.",
                "বারান্দাতেও সহজে বাড়ে; নিয়মিত আগা ছাঁটলে পাতা ঘন হয়।",
                90, 14.0, 34.0, true));

        allCatalog.add(new NurseryItem(
                "roof_vermicompost", CAT_ROOFTOP,
                "Organic Vermicompost + Cocopeat", "অর্গানিক কেঁচো সার ও কোকোপিট মিক্স",
                "3 kg ready soil pack", "৩ কেজি রেডি পটিং মিক্স",
                "Ready-to-plant media • Moisture lock", "রোপণের রেডি মাটি • আর্দ্রতা ধরে রাখে",
                "Ideal potting blend for rooftops; keeps roots cool and aerated.",
                "ছাদবাগানের টব ও বীজতলার জন্য আদর্শ; শিকড়ে বাতাস চলাচল বাড়ায়।",
                110, 5.0, 45.0, true));
    }

    private void setupSearchAndFilters() {
        binding.etSeedSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.ROOT) : "";
                updateFilteredCatalog();
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        binding.chipGroupNurseryFilter.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            int id = checkedIds.get(0);
            if (id == R.id.chip_filter_best) selectedCategory = CAT_BEST;
            else if (id == R.id.chip_filter_seeds) selectedCategory = CAT_SEEDS;
            else if (id == R.id.chip_filter_saplings) selectedCategory = CAT_SAPLINGS;
            else if (id == R.id.chip_filter_rooftop) selectedCategory = CAT_ROOFTOP;
            else selectedCategory = CAT_ALL;
            updateFilteredCatalog();
        });
    }

    private void loadLiveWeather() {
        repository.loadWeather(
                prefs.getActiveLocationName(),
                prefs.getActiveLocationAdmin(),
                prefs.getActiveLocationCountry(),
                prefs.getActiveLat(),
                prefs.getActiveLon(),
                new WeatherRepository.ResultCallback<WeatherSnapshot>() {
                    @Override
                    public void onSuccess(WeatherSnapshot data) {
                        if (isFinishing() || isDestroyed()) return;
                        currentSnapshot = data;
                        renderWeatherBanner(data);
                        updateFilteredCatalog();
                    }

                    @Override
                    public void onError(String message) {
                        if (isFinishing() || isDestroyed()) return;
                        boolean isBn = prefs.isBengali();
                        binding.tvNurseryWeatherTitle.setText(isBn
                                ? prefs.getActiveLocationName() + " • নার্সারি ক্যাটালগ"
                                : prefs.getActiveLocationName() + " • Nursery Catalog");
                        binding.tvNurseryWeatherTip.setText(isBn
                                ? "সকালে বা বিকেলে চারা রোপণ ও বীজ বপন করলে চারা দ্রুত শিকড় ধরে।"
                                : "Morning or late afternoon planting reduces transplant shock.");
                    }
                }
        );
    }

    private void renderWeatherBanner(@NonNull WeatherSnapshot s) {
        boolean isBn = prefs.isBengali();
        String tempStr = WeatherFormatter.formatTemp(s.temperatureC, prefs);
        int rainProb = s.daily != null && !s.daily.isEmpty() ? s.daily.get(0).rainProbabilityMax : 0;

        if (isBn) {
            binding.tvNurseryWeatherTitle.setText(String.format(Locale.US,
                    "%s • %s • আর্দ্রতা %d%% • বৃষ্টি %d%%",
                    s.locationName, tempStr, s.humidity, rainProb));
            if (rainProb >= 65) {
                binding.tvNurseryWeatherTip.setText("আজ বৃষ্টির সম্ভাবনা বেশি — কলম চারা রোপণের আগে পানি নিষ্কাশন নিশ্চিত করুন, বীজতলায় ছাউনি দিন।");
            } else if (s.temperatureC >= 34.0) {
                binding.tvNurseryWeatherTip.setText("তাপমাত্রা বেশি — বিকেলে চারা রোপণ করুন এবং নতুন চারায় হালকা ছায়া ও মালচিং দিন।");
            } else if (s.temperatureC <= 15.0) {
                binding.tvNurseryWeatherTip.setText("শীতল আবহাওয়া — টমেটো, ধনেপাতা, লাউ ও গোলাপ রোপণের জন্য দারুণ সময়!");
            } else {
                binding.tvNurseryWeatherTip.setText("আজ বীজ বপন, কলম চারা রোপণ ও ছাদবাগান পরিচর্যার জন্য অত্যন্ত উপযোগী আবহাওয়া।");
            }
        } else {
            binding.tvNurseryWeatherTitle.setText(String.format(Locale.US,
                    "%s • %s • Humidity %d%% • Rain %d%%",
                    s.locationName, tempStr, s.humidity, rainProb));
            if (rainProb >= 65) {
                binding.tvNurseryWeatherTip.setText("High rain chance today — ensure pot drainage and shelter freshly sown seed trays.");
            } else if (s.temperatureC >= 34.0) {
                binding.tvNurseryWeatherTip.setText("Warm conditions — transplant saplings in late afternoon and mulch soil.");
            } else if (s.temperatureC <= 15.0) {
                binding.tvNurseryWeatherTip.setText("Cool weather — prime window for winter vegetables, coriander, and roses!");
            } else {
                binding.tvNurseryWeatherTip.setText("Balanced weather today — ideal window for sowing seeds and planting saplings.");
            }
        }
    }

    /**
     * Returns 2 = Ideal Today, 1 = Good Season, 0 = Needs Shade/Care based on live Open-Meteo snapshot.
     */
    private int evaluateSuitability(@NonNull NurseryItem item) {
        if (currentSnapshot == null) return 1;
        double t = currentSnapshot.temperatureC;
        int rainProb = currentSnapshot.daily != null && !currentSnapshot.daily.isEmpty()
                ? currentSnapshot.daily.get(0).rainProbabilityMax : 0;
        boolean heavyRainRisk = rainProb >= 70 && !item.toleratesHeavyRain;
        if (!heavyRainRisk && t >= item.minIdealTemp && t <= item.maxIdealTemp) {
            return 2;
        }
        if (!heavyRainRisk && t >= (item.minIdealTemp - 4.0) && t <= (item.maxIdealTemp + 4.0)) {
            return 1;
        }
        return 0;
    }

    private void updateFilteredCatalog() {
        List<NurseryItem> filtered = new ArrayList<>();
        for (NurseryItem item : allCatalog) {
            if (CAT_BEST.equals(selectedCategory)) {
                if (evaluateSuitability(item) < 2) continue;
            } else if (!CAT_ALL.equals(selectedCategory)) {
                if (!selectedCategory.equals(item.category)) continue;
            }
            if (!searchQuery.isEmpty()) {
                String haystack = (item.nameEn + " " + item.nameBn + " " + item.metaEn + " " + item.metaBn).toLowerCase(Locale.ROOT);
                if (!haystack.contains(searchQuery)) continue;
            }
            filtered.add(item);
        }
        adapter.submit(filtered);

        boolean isBn = prefs.isBengali();
        binding.tvCatalogCount.setText(isBn
                ? String.format(Locale.US, "উপলব্ধ আইটেম: %dটি", filtered.size())
                : String.format(Locale.US, "Available items: %d", filtered.size()));

        if (filtered.isEmpty()) {
            binding.tvSeedEmptySearch.setVisibility(View.VISIBLE);
            binding.tvSeedEmptySearch.setText(isBn
                    ? "এই ফিল্টারে কোনো বীজ বা চারা পাওয়া যায়নি। অন্য ক্যাটাগরি বা নাম দিয়ে খুঁজুন।"
                    : "No seeds or saplings match this filter. Try another category or keyword.");
        } else {
            binding.tvSeedEmptySearch.setVisibility(View.GONE);
        }
    }

    private void askNurseryAiAdvisor() {
        if (currentSnapshot == null) {
            Toast.makeText(this, prefs.isBengali()
                    ? "লাইভ আবহাওয়ার তথ্য লোড হচ্ছে..."
                    : "Waiting for live weather data...", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean isBn = prefs.isBengali();
        String cacheKey = "nursery_ai_" + currentSnapshot.locationName + "_" + selectedCategory + "_" + (isBn ? "bn" : "en");
        String cached = AiQuotaManager.getCachedSummary(this, cacheKey);
        if (cached != null) {
            binding.cardSeedAiResult.setVisibility(View.VISIBLE);
            binding.progressSeedAi.setVisibility(View.GONE);
            binding.tvSeedAiBody.setText(MarkdownFormatter.format(cached));
            return;
        }

        binding.cardSeedAiResult.setVisibility(View.VISIBLE);
        binding.progressSeedAi.setVisibility(View.VISIBLE);
        binding.tvSeedAiBody.setText(R.string.seed_ai_loading);
        binding.btnAskNurseryAi.setEnabled(false);

        StringBuilder bagSummary = new StringBuilder();
        for (NurseryItem item : allCatalog) {
            Integer q = bagQuantities.get(item.id);
            if (q != null && q > 0) {
                if (bagSummary.length() > 0) bagSummary.append(", ");
                bagSummary.append(isBn ? item.nameBn : item.nameEn).append(" x").append(q);
            }
        }

        String sysPrompt = isBn
                ? "আপনি বাংলাদেশের নার্সারি, বীজ ও ছাদবাগান বিশেষজ্ঞ (WeatherBird AI)। কখনো \"নমস্কার\" বা ওয়েবসাইট লিংক লিখবেন না। নিচের লাইভ আবহাওয়া দেখে ৪টি সংক্ষিপ্ত ও কার্যকর পয়েন্টে বলুন: (১) আজ কোন বীজ বা কলম চারা রোপণ করা সবচেয়ে ভালো, (২) মাটি তৈরি ও পানি দেওয়ার সঠিক সময়, (৩) আগামী ৩–৫ দিনের আবহাওয়ায় চারা সুরক্ষার টিপস।\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Local Planting Weather")
                : "You are a Bangladesh nursery, seeds & rooftop gardening specialist (WeatherBird AI). Give 4 concise, actionable bullet points based strictly on the live weather below: (1) best seeds or saplings to plant today, (2) soil/watering timing, (3) 3-5 day weather protection tips.\n\n"
                + MeghdootAiClient.formatSnapshotContext(currentSnapshot, "Local Planting Weather");

        String userPrompt = bagSummary.length() > 0
                ? "Selected nursery items: " + bagSummary + ". Category: " + selectedCategory + ". Give tailored planting advice."
                : "Selected category: " + selectedCategory + ". Recommend the best seeds and fruit/rooftop saplings for today's weather.";

        MeghdootAiClient.generateGroundedStream(this, sysPrompt, userPrompt, isBn, new MeghdootAiClient.StreamCallback() {
            @Override
            public void onChunk(String partialFullText) {
                if (isFinishing() || isDestroyed()) return;
                binding.tvSeedAiBody.setText(MarkdownFormatter.format(partialFullText));
            }

            @Override
            public void onComplete(String fullText) {
                if (isFinishing() || isDestroyed()) return;
                AiQuotaManager.putCachedSummary(SeedNurseryActivity.this, cacheKey, fullText);
                binding.progressSeedAi.setVisibility(View.GONE);
                binding.tvSeedAiBody.setText(MarkdownFormatter.format(fullText));
                binding.btnAskNurseryAi.setEnabled(true);
            }

            @Override
            public void onError(String userMessage) {
                if (isFinishing() || isDestroyed()) return;
                binding.progressSeedAi.setVisibility(View.GONE);
                binding.tvSeedAiBody.setText(userMessage);
                binding.btnAskNurseryAi.setEnabled(true);
            }
        });
    }

    private void adjustBag(@NonNull String itemId, int delta) {
        int current = bagQuantities.containsKey(itemId) ? bagQuantities.get(itemId) : 0;
        int next = Math.max(0, Math.min(25, current + delta));
        if (next == 0) {
            bagQuantities.remove(itemId);
        } else {
            bagQuantities.put(itemId, next);
        }
        saveBagToPrefs();
        updateBagBar();
        adapter.notifyDataSetChanged();
    }

    private void updateBagBar() {
        int totalQty = 0;
        int totalPrice = 0;
        for (NurseryItem item : allCatalog) {
            Integer q = bagQuantities.get(item.id);
            if (q != null && q > 0) {
                totalQty += q;
                totalPrice += q * item.priceBdt;
            }
        }
        if (totalQty <= 0) {
            binding.cardBagBar.setVisibility(View.GONE);
            return;
        }
        binding.cardBagBar.setVisibility(View.VISIBLE);
        boolean isBn = prefs.isBengali();
        binding.tvBagSummaryTitle.setText(isBn
                ? String.format(Locale.US, "%dটি আইটেম • মোট ৳%d", totalQty, totalPrice)
                : String.format(Locale.US, "%d items • Total ৳%d", totalQty, totalPrice));
        binding.tvBagSummarySub.setText(isBn
                ? "WeatherBird নার্সারি অর্ডার তালিকা প্রস্তুত"
                : "WeatherBird Nursery order slip ready");
    }

    private void openBagBottomSheet() {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        View sheet = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_seed_bag, null);
        dialog.setContentView(sheet);

        TextView tvSlip = sheet.findViewById(R.id.tv_bag_order_slip);
        TextView tvTotal = sheet.findViewById(R.id.tv_bag_total);
        MaterialButton btnClear = sheet.findViewById(R.id.btn_bag_clear);
        MaterialButton btnCopy = sheet.findViewById(R.id.btn_bag_copy);
        MaterialButton btnShare = sheet.findViewById(R.id.btn_bag_share);
        MaterialButton btnCall = sheet.findViewById(R.id.btn_bag_call);

        String slipText = buildOrderSlipText();
        int totalPrice = computeBagTotal();
        boolean isBn = prefs.isBengali();

        tvSlip.setText(slipText.isEmpty() ? getString(R.string.seed_bag_empty) : slipText);
        tvTotal.setText(isBn
                ? String.format(Locale.US, "আনুমানিক মোট: ৳%d", totalPrice)
                : String.format(Locale.US, "Estimated Total: ৳%d", totalPrice));

        btnClear.setOnClickListener(v -> {
            bagQuantities.clear();
            saveBagToPrefs();
            updateBagBar();
            adapter.notifyDataSetChanged();
            dialog.dismiss();
        });

        btnCopy.setOnClickListener(v -> {
            if (slipText.isEmpty()) return;
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("WeatherBird Nursery Order", slipText));
                Toast.makeText(this, R.string.seed_copied_toast, Toast.LENGTH_SHORT).show();
            }
        });

        btnShare.setOnClickListener(v -> {
            if (slipText.isEmpty()) return;
            Intent share = new Intent(Intent.ACTION_SEND);
            share.setType("text/plain");
            share.putExtra(Intent.EXTRA_SUBJECT, getString(R.string.seed_bag_title));
            share.putExtra(Intent.EXTRA_TEXT, slipText);
            startActivity(Intent.createChooser(share, getString(R.string.seed_bag_share)));
        });

        btnCall.setOnClickListener(v -> {
            Intent dial = new Intent(Intent.ACTION_DIAL, Uri.parse(HELPLINE_TEL));
            startActivity(dial);
        });

        dialog.show();
    }

    private int computeBagTotal() {
        int total = 0;
        for (NurseryItem item : allCatalog) {
            Integer q = bagQuantities.get(item.id);
            if (q != null && q > 0) total += q * item.priceBdt;
        }
        return total;
    }

    private String buildOrderSlipText() {
        boolean isBn = prefs.isBengali();
        StringBuilder sb = new StringBuilder();
        int idx = 1;
        int total = 0;
        for (NurseryItem item : allCatalog) {
            Integer q = bagQuantities.get(item.id);
            if (q == null || q <= 0) continue;
            int lineTotal = q * item.priceBdt;
            total += lineTotal;
            sb.append(idx++).append(". ")
                    .append(isBn ? item.nameBn : item.nameEn)
                    .append(" (").append(q).append(" × ৳").append(item.priceBdt)
                    .append(") = ৳").append(lineTotal).append("\n");
        }
        if (sb.length() == 0) return "";
        String header = isBn
                ? "WeatherBird বীজ ও নার্সারি অর্ডার তালিকা\nএলাকা: " + prefs.getActiveLocationName() + "\n────────────────────\n"
                : "WeatherBird Seed & Nursery Order Slip\nLocation: " + prefs.getActiveLocationName() + "\n────────────────────\n";
        String footer = isBn
                ? "────────────────────\nআনুমানিক মোট: ৳" + total
                : "────────────────────\nEstimated Total: ৳" + total;
        return header + sb + footer;
    }

    private void loadBagFromPrefs() {
        bagQuantities.clear();
        SharedPreferences sp = getSharedPreferences(PREF_BAG, MODE_PRIVATE);
        String raw = sp.getString(KEY_BAG_JSON, null);
        if (raw == null || raw.isEmpty()) return;
        try {
            JSONObject obj = new JSONObject(raw);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                int v = obj.optInt(k, 0);
                if (v > 0) bagQuantities.put(k, v);
            }
        } catch (Exception ignored) {}
    }

    private void saveBagToPrefs() {
        try {
            JSONObject obj = new JSONObject();
            for (Map.Entry<String, Integer> e : bagQuantities.entrySet()) {
                if (e.getValue() != null && e.getValue() > 0) {
                    obj.put(e.getKey(), e.getValue());
                }
            }
            getSharedPreferences(PREF_BAG, MODE_PRIVATE)
                    .edit()
                    .putString(KEY_BAG_JSON, obj.toString())
                    .apply();
        } catch (Exception ignored) {}
    }

    private final class CatalogAdapter extends RecyclerView.Adapter<CatalogAdapter.Holder> {
        private final List<NurseryItem> items = new ArrayList<>();

        void submit(List<NurseryItem> list) {
            items.clear();
            items.addAll(list);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_seed_nursery_product, parent, false);
            return new Holder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder h, int position) {
            NurseryItem item = items.get(position);
            boolean isBn = prefs.isBengali();

            h.tvName.setText(isBn ? item.nameBn : item.nameEn);
            h.tvMeta.setText(isBn ? item.metaBn : item.metaEn);
            h.tvCare.setText(isBn ? item.careBn : item.careEn);
            h.tvPrice.setText(String.format(Locale.US, "৳%d / %s",
                    item.priceBdt, isBn ? item.unitBn : item.unitEn));
            h.tvTempRange.setText(isBn
                    ? String.format(Locale.US, "উপযোগী তাপমাত্রা: %d°–%d°C",
                    Math.round(item.minIdealTemp), Math.round(item.maxIdealTemp))
                    : String.format(Locale.US, "Ideal range: %d°–%d°C",
                    Math.round(item.minIdealTemp), Math.round(item.maxIdealTemp)));

            // Category accent icon circle
            int bgRes = R.color.dock_nursery_bg;
            int fgRes = R.color.dock_nursery_fg;
            if (CAT_SEEDS.equals(item.category)) {
                bgRes = R.color.dock_agri_bg;
                fgRes = R.color.dock_agri_fg;
            } else if (CAT_ROOFTOP.equals(item.category)) {
                bgRes = R.color.dock_calendar_bg;
                fgRes = R.color.dock_calendar_fg;
            }
            h.frameIcon.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(SeedNurseryActivity.this, bgRes)));
            h.imgIcon.setImageTintList(ColorStateList.valueOf(ContextCompat.getColor(SeedNurseryActivity.this, fgRes)));

            // Weather suitability badge
            int level = evaluateSuitability(item);
            if (level == 2) {
                h.tvBadge.setText(R.string.seed_badge_ideal);
                h.tvBadge.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(SeedNurseryActivity.this, R.color.severity_info_bg)));
                h.tvBadge.setTextColor(ContextCompat.getColor(SeedNurseryActivity.this, R.color.severity_info_text));
            } else if (level == 1) {
                h.tvBadge.setText(R.string.seed_badge_good);
                h.tvBadge.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(SeedNurseryActivity.this, R.color.dock_cards_bg)));
                h.tvBadge.setTextColor(ContextCompat.getColor(SeedNurseryActivity.this, R.color.dock_cards_fg));
            } else {
                h.tvBadge.setText(R.string.seed_badge_care);
                h.tvBadge.setBackgroundTintList(ColorStateList.valueOf(ContextCompat.getColor(SeedNurseryActivity.this, R.color.severity_advisory_bg)));
                h.tvBadge.setTextColor(ContextCompat.getColor(SeedNurseryActivity.this, R.color.severity_advisory_text));
            }

            int qty = bagQuantities.containsKey(item.id) ? bagQuantities.get(item.id) : 0;
            if (qty <= 0) {
                h.btnAdd.setVisibility(View.VISIBLE);
                h.layoutStepper.setVisibility(View.GONE);
            } else {
                h.btnAdd.setVisibility(View.GONE);
                h.layoutStepper.setVisibility(View.VISIBLE);
                h.tvQty.setText(String.valueOf(qty));
            }

            h.btnAdd.setOnClickListener(v -> adjustBag(item.id, 1));
            h.btnPlus.setOnClickListener(v -> adjustBag(item.id, 1));
            h.btnMinus.setOnClickListener(v -> adjustBag(item.id, -1));
        }

        @Override
        public int getItemCount() {
            return items.size();
        }

        final class Holder extends RecyclerView.ViewHolder {
            final FrameLayout frameIcon;
            final ImageView imgIcon;
            final TextView tvName, tvBadge, tvMeta, tvCare, tvPrice, tvTempRange, tvQty;
            final MaterialButton btnAdd, btnMinus, btnPlus;
            final LinearLayout layoutStepper;

            Holder(@NonNull View itemView) {
                super(itemView);
                frameIcon = itemView.findViewById(R.id.frame_product_icon);
                imgIcon = itemView.findViewById(R.id.img_product_icon);
                tvName = itemView.findViewById(R.id.tv_product_name);
                tvBadge = itemView.findViewById(R.id.tv_suitability_badge);
                tvMeta = itemView.findViewById(R.id.tv_product_meta);
                tvCare = itemView.findViewById(R.id.tv_product_care);
                tvPrice = itemView.findViewById(R.id.tv_product_price);
                tvTempRange = itemView.findViewById(R.id.tv_product_temp_range);
                btnAdd = itemView.findViewById(R.id.btn_add_item);
                layoutStepper = itemView.findViewById(R.id.layout_qty_stepper);
                btnMinus = itemView.findViewById(R.id.btn_qty_minus);
                btnPlus = itemView.findViewById(R.id.btn_qty_plus);
                tvQty = itemView.findViewById(R.id.tv_qty_count);
            }
        }
    }
}
