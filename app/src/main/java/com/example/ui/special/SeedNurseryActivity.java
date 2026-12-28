package com.example.ui.special;

import android.graphics.Rect;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.DrawableRes;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.R;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivitySeedNurseryBinding;
import com.example.databinding.BottomSheetStoreProductDetailBinding;
import com.example.databinding.ItemSeedNurseryProductBinding;
import com.example.ui.common.UiInsetsHelper;
import com.google.android.material.bottomsheet.BottomSheetDialog;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Kaktarua Store — Minimal Glassmorphism Catalog Showcase featuring weather instruments,
 * certified hybrid seeds, and grafted fruit saplings.
 * All catalog items are currently presented in Out-of-Stock preview mode ahead of checkout launch.
 */
public class SeedNurseryActivity extends AppCompatActivity {

    private static final String CAT_ALL = "ALL";
    private static final String CAT_INSTRUMENT = "INSTRUMENT";
    private static final String CAT_SEED = "SEED";
    private static final String CAT_SAPLING = "SAPLING";

    private ActivitySeedNurseryBinding binding;
    private PreferencesManager prefs;
    private boolean isBn = true;

    private final List<StoreProduct> fullCatalog = new ArrayList<>();
    private final List<StoreProduct> visibleCatalog = new ArrayList<>();
    private StoreProductAdapter adapter;

    private String activeCategory = CAT_ALL;
    private String searchQuery = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySeedNurseryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        prefs = new PreferencesManager(this);
        isBn = prefs.isBengali();

        binding.btnStoreBack.setOnClickListener(v -> finish());

        buildCatalog();
        setupGrid();
        setupSearchAndFilters();
        applyFilters();
    }

    private void setupGrid() {
        adapter = new StoreProductAdapter();
        binding.rvStoreProducts.setLayoutManager(new GridLayoutManager(this, 2));
        binding.rvStoreProducts.setAdapter(adapter);
        int spacingPx = Math.round(12f * getResources().getDisplayMetrics().density);
        binding.rvStoreProducts.addItemDecoration(new GridSpacingDecoration(2, spacingPx));
    }

    private void setupSearchAndFilters() {
        binding.etStoreSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                searchQuery = s == null ? "" : s.toString().trim().toLowerCase(Locale.ROOT);
                binding.btnClearSearch.setVisibility(searchQuery.isEmpty() ? View.GONE : View.VISIBLE);
                applyFilters();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        binding.btnClearSearch.setOnClickListener(v -> binding.etStoreSearch.setText(""));

        binding.chipGroupStoreCategory.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds == null || checkedIds.isEmpty()) {
                activeCategory = CAT_ALL;
            } else {
                int id = checkedIds.get(0);
                if (id == R.id.chip_store_instruments) {
                    activeCategory = CAT_INSTRUMENT;
                } else if (id == R.id.chip_store_seeds) {
                    activeCategory = CAT_SEED;
                } else if (id == R.id.chip_store_saplings) {
                    activeCategory = CAT_SAPLING;
                } else {
                    activeCategory = CAT_ALL;
                }
            }
            applyFilters();
        });
    }

    private void applyFilters() {
        visibleCatalog.clear();
        for (StoreProduct p : fullCatalog) {
            boolean matchesCategory = CAT_ALL.equals(activeCategory) || activeCategory.equals(p.category);
            if (!matchesCategory) continue;

            if (!searchQuery.isEmpty()) {
                String haystack = (p.nameBn + " " + p.nameEn + " " + p.specBn + " " + p.specEn + " "
                        + p.descBn + " " + p.descEn).toLowerCase(Locale.ROOT);
                if (!haystack.contains(searchQuery)) continue;
            }
            visibleCatalog.add(p);
        }

        adapter.notifyDataSetChanged();

        String rawCount = getString(R.string.store_items_count, visibleCatalog.size());
        binding.tvStoreCount.setText(isBn ? toBengaliDigits(rawCount) : rawCount);

        boolean empty = visibleCatalog.isEmpty();
        binding.rvStoreProducts.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.layoutStoreEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
    }

    private void buildCatalog() {
        fullCatalog.clear();

        // 1. Weather Instruments (4 items)
        fullCatalog.add(new StoreProduct(
                "inst_thermometer",
                CAT_INSTRUMENT,
                R.drawable.img_store_thermometer,
                "ডিজিটাল থার্মোমিটার ও হাইগ্রোমিটার",
                "Digital Thermometer & Hygrometer",
                "তাপমাত্রা + আর্দ্রতা • LCD ডিসপ্লে",
                "Temp + Humidity • LCD Display",
                750,
                "4.9",
                "ঘর, গ্রিনহাউস কিংবা পোল্ট্রি-কৃষি শেডের তাপমাত্রা ও বাতাসের আর্দ্রতা তাৎক্ষণিক পরিমাপের জন্য নির্ভুল ডিজিটাল স্টেশন।",
                "High-precision desktop and wall-mountable digital station for real-time indoor, greenhouse, and farm shed temperature and humidity monitoring.",
                "• পরিমাপ সীমা: -১০°সে থেকে +৫০°সে | আর্দ্রতা ১০%–৯৯%\n• বড় ও স্পষ্ট এলসিডি স্ক্রিন ও ম্যাক্স/মিন মেমোরি\n• টেবিল স্ট্যান্ড ও ওয়াল মাউন্ট সুবিধা",
                "• Range: -10°C to +50°C | Humidity 10%–99% RH\n• Crisp high-contrast LCD with Max/Min memory\n• Integrated fold-out desk stand & wall mount"
        ));

        fullCatalog.add(new StoreProduct(
                "inst_soil_meter",
                CAT_INSTRUMENT,
                R.drawable.img_store_soil_meter,
                "৩-ইন-১ সয়েল পিএইচ ও আর্দ্রতা মিটার",
                "3-in-1 Soil pH & Moisture Meter",
                "আর্দ্রতা • pH • সূর্যালোক সেন্সর",
                "Moisture • pH • Sunlight Probe",
                980,
                "4.8",
                "মাটির আর্দ্রতা, অম্লতা-ক্ষারত্ব (pH) এবং সূর্যালোকের তীব্রতা ব্যাটারি ছাড়াই মাপার নির্ভরযোগ্য কৃষি যন্ত্র।",
                "Battery-free dual-probe agricultural tester for instant soil moisture, pH balance, and ambient sunlight readings in gardens or crop fields.",
                "• কোনো ব্যাটারির প্রয়োজন নেই — সরাসরি মাটিতে বসিয়ে পাঠ নিন\n• ডুয়াল স্টেইনলেস স্টিল সেন্সর প্রোব\n• ছাদবাগান, নার্সারি ও ফসলের জমির জন্য উপযোগী",
                "• Zero batteries required — plug-and-read analog dial\n• Corrosion-resistant dual stainless steel probes\n• Ideal for rooftop planters, nurseries & open fields"
        ));

        fullCatalog.add(new StoreProduct(
                "inst_rain_gauge",
                CAT_INSTRUMENT,
                R.drawable.img_store_rain_gauge,
                "নির্ভুল বৃষ্টিপাত মাপক (রেইন গেজ)",
                "Precision Cylindrical Rain Gauge",
                "০–৫০ মিমি স্কেল • মাউন্ট ব্র্যাকেট",
                "0–50 mm Scale • Mounting Bracket",
                620,
                "4.9",
                "স্থানীয় বৃষ্টিপাতের পরিমাণ মিলিমিটারে নির্ভুলভাবে পরিমাপের জন্য স্বচ্ছ এক্রিলিক সিলিন্ডার রেইন গেজ।",
                "Crystal-clear calibrated acrylic rain gauge engineered for accurate daily millimeter rainfall logging at home, schools, or farms.",
                "• স্পষ্ট মিলিমিটার দাগাঙ্কিত UV-প্রতিরোধী স্বচ্ছ বডি\n• সহজে স্থাপনের জন্য মেটাল ব্র্যাকেট ও স্ক্রু সংযুক্ত\n• ফানেল টপ যা বাষ্পীভবন কমিয়ে সঠিক পাঠ দেয়",
                "• Crisp millimeter graduations on UV-resistant cylinder\n• Includes sturdy bracket for fence or post mounting\n• Anti-evaporation funnel top for accurate readings"
        ));

        fullCatalog.add(new StoreProduct(
                "inst_anemometer",
                CAT_INSTRUMENT,
                R.drawable.img_store_anemometer,
                "ডিজিটাল উইন্ড স্পিড অ্যানিমোমিটার",
                "Digital Wind Speed Anemometer",
                "হ্যান্ডহেল্ড • কিমি/ঘণ্টা ও নটস",
                "Handheld • km/h, m/s & Knots",
                1850,
                "4.8",
                "কালবৈশাখী, ঝোড়ো হাওয়া কিংবা কৃষি স্প্রে করার আগে বাতাসের সঠিক গতিবেগ পরিমাপের পকেট ডিজিটাল অ্যানিমোমিটার।",
                "Compact handheld vane anemometer measuring wind speed in km/h, m/s, and knots—built for weather observers, drone flyers, and safe crop spraying.",
                "• ব্যাকলিট এলসিডি স্ক্রিন ও MAX/AVG রিডিং মোড\n• কম ঘর্ষণযুক্ত হাই-সেন্সিটিভ ইমপেলার ফ্যান\n• শক-প্রতিরোধী রাবার গ্রিপ বডি",
                "• Backlit LCD with real-time MAX / AVG wind tracking\n• Low-friction sensitive vane impeller\n• Rugged slip-resistant protective grip casing"
        ));

        // 2. Certified Hybrid Seeds (3 items)
        fullCatalog.add(new StoreProduct(
                "seed_bari_tomato",
                CAT_SEED,
                R.drawable.img_store_tomato_seeds,
                "বারি হাইব্রিড টমেটো বীজ",
                "BARI Hybrid Tomato Seeds",
                "১০ গ্রাম সিলড প্যাক • ৮৫%+ অঙ্কুরোদগম",
                "10g Sealed Pack • 85%+ Germination",
                95,
                "4.9",
                "তাপসহনশীল ও উচ্চফলনশীল হাইব্রিড টমেটো জাত, যা ছাদবাগান ও মাঠ পর্যায়ে দারুণ ফলন দেয়।",
                "High-yielding, heat-tolerant hybrid tomato seeds selected for strong disease resistance and firm, juicy fruit across home gardens and farms.",
                "• রোপণের ৬৫–৭৫ দিনের মধ্যে প্রথম ফলন সংগ্রহ\n• ব্যাকটেরিয়াল উইল্ট ও ভাইরাস প্রতিরোধী জাত\n• ছাদবাগানের টব ও খোলা জমির জন্য উপযোগী",
                "• First harvest in 65–75 days after transplanting\n• Strong tolerance against bacterial wilt\n• Thrives in both rooftop containers and open beds"
        ));

        fullCatalog.add(new StoreProduct(
                "seed_bogura_chili",
                CAT_SEED,
                R.drawable.img_store_chili_seeds,
                "হাইব্রিড বগুড়া মরিচ বীজ",
                "Hybrid Bogura Chili Seeds",
                "১০ গ্রাম প্যাক • উচ্চ ঝাল ও ফলন",
                "10g Pack • High Yield & Pungency",
                110,
                "4.8",
                "চকচকে গাঢ় সবুজ ও সুগন্ধি ঝাল মরিচের বাছাইকৃত হাইব্রিড বীজ, যা দীর্ঘ সময় ধরে ফলন দেয়।",
                "Vigorous hybrid chili seeds producing glossy, aromatic, high-pungency peppers with extended picking cycles throughout the season.",
                "• অঙ্কুরোদগম হার ৮৫% এর বেশি\n• রোপণের ৫৫–৬৫ দিনে মরিচ তোলার উপযোগী\n• ছাদ ও বাড়ির আঙিনায় সহজ পরিচর্যা",
                "• 85%+ lab-tested germination purity\n• Ready for green harvest in 55–65 days\n• Compact branching ideal for pots & kitchen gardens"
        ));

        fullCatalog.add(new StoreProduct(
                "seed_deshi_coriander",
                CAT_SEED,
                R.drawable.img_store_coriander_seeds,
                "সুগন্ধি দেশি ধনেপাতা বীজ",
                "Aromatic Deshi Coriander Seeds",
                "৫০ গ্রাম প্যাক • দ্রুত অঙ্কুরোদগম",
                "50g Pack • Fast-Sprouting Variety",
                65,
                "4.7",
                "তীব্র প্রাকৃতিক সুগন্ধিযুক্ত দেশি ধনেপাতার উন্নত বীজ, যা মাত্র ৩০–৩৫ দিনেই সংগ্রহযোগ্য হয়।",
                "Traditional aromatic coriander seed stock selected for rapid sprouting, tender stems, and rich fragrance within 30–35 days.",
                "• বপনের আগে ৮–১০ ঘণ্টা পানিতে ভিজিয়ে নিলে দ্রুত গজায়\n• ৩০–৩৫ দিনে তাজা পাতা সংগ্রহের উপযোগী\n• ট্রে, টব বা বাড়ির উঠোনে চাষের জন্য আদর্শ",
                "• Pre-soak 8–10 hours for rapid uniform sprouting\n• Fresh aromatic harvest in 30–35 days\n• Perfect for trays, balcony pots, and backyard plots"
        ));

        // 3. Grafted Fruit Saplings (3 items)
        fullCatalog.add(new StoreProduct(
                "sapling_haribhanga_mango",
                CAT_SAPLING,
                R.drawable.img_store_mango_sapling,
                "হাঁড়িভাঙ্গা আমের কলমের চারা",
                "Haribhanga Mango Grafted Sapling",
                "২.৫–৩ ফুট সুস্থ চারা • পলিব্যাগ",
                "2.5–3 ft Healthy Sapling • Polybag",
                320,
                "5.0",
                "রংপুরের বিখ্যাত আঁশবিহীন ও অতি মিষ্টি হাঁড়িভাঙ্গা আমের মানসম্মত জোড়কলম চারা।",
                "Authentic Rangpur Haribhanga grafted mango sapling grown from certified mother stock—famed for fiberless, intensely sweet golden flesh.",
                "• মাতৃগাছ থেকে তৈরি ১০০% বিশুদ্ধ জোড়কলম\n• ২–৩ বছরের মধ্যেই ফলন শুরু হয়\n• শিকড় সুরক্ষিত স্বাস্থ্যবান গ্রো-ব্যাগ চারা",
                "• 100% true-to-type graft from certified mother trees\n• Begins fruiting within 2–3 years of planting\n• Established root system in durable nursery grow bag"
        ));

        fullCatalog.add(new StoreProduct(
                "sapling_thai7_guava",
                CAT_SAPLING,
                R.drawable.img_store_guava_sapling,
                "থাই-৭ মিষ্টি পেয়ারার কলম চারা",
                "Thai-7 Sweet Guava Grafted Sapling",
                "২ ফুট ঝোপালো চারা • বারোমাসি",
                "2 ft Bushy Sapling • Year-Round",
                210,
                "4.9",
                "কচকচে, কম বীজযুক্ত ও মিষ্টি থাই-৭ পেয়ারার সুস্থ কলম চারা, যা ছাদবাগানের ড্রামেও প্রচুর ফল দেয়।",
                "Vigorous Thai-7 grafted guava sapling prized for crisp texture, high sweetness, minimal seeds, and dependable fruiting in rooftop drums.",
                "• রোপণের ৬–৮ মাসের মধ্যেই ফুল ও ফল আসে\n• ছাদবাগানের হাফ-ড্রাম বা জিও ব্যাগে দারুণ মানানসই\n• প্রতিটি ফলের গড় ওজন ৩০০–৫০০ গ্রাম",
                "• Flowers and fruits within 6–8 months of planting\n• Ideal for rooftop drums, geo-bags, and home orchards\n• Large crisp fruit averaging 300–500g each"
        ));

        fullCatalog.add(new StoreProduct(
                "sapling_bari1_malta",
                CAT_SAPLING,
                R.drawable.img_store_malta_sapling,
                "বারি-১ মিষ্টি মাল্টা কলম চারা",
                "BARI-1 Sweet Malta Grafted Sapling",
                "২.৫ ফুট চারা • রসালো ও মিষ্টি",
                "2.5 ft Grafted • Juicy Sweet Citrus",
                260,
                "4.9",
                "বাংলাদেশের আবহাওয়ায় সবচেয়ে সফল ও মিষ্টি বারি-১ মাল্টার সুস্থ কলম চারা—রসালো ও কম বীজযুক্ত।",
                "Bangladesh's most reliable BARI-1 sweet green malta grafted sapling, celebrated for abundant sweet juice and strong adaptation to local weather.",
                "• ফলের নিচে চিরাচরিত পয়সার মতো চিহ্নযুক্ত আসল বারি-১ জাত\n• ছাদবাগান ও বাণিজ্যিক বাগান উভয়ের জন্য উপযুক্ত\n• ১–১.৫ বছরের মধ্যে নিয়মিত ফলন দেয়",
                "• Authentic BARI-1 cultivar with signature coin-ring base\n• Thrives in both rooftop pots and commercial orchards\n• Regular heavy fruiting within 12–18 months"
        ));
    }

    private String formatPrice(int priceBdt) {
        String formatted = String.format(Locale.US, "৳ %,d", priceBdt);
        return isBn ? toBengaliDigits(formatted) : formatted;
    }

    private String formatRating(String rating) {
        String raw = "★ " + rating;
        return isBn ? toBengaliDigits(raw) : raw;
    }

    private static String toBengaliDigits(@NonNull String input) {
        char[] bn = {'০', '১', '২', '৩', '৪', '৫', '৬', '৭', '৮', '৯'};
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= '0' && c <= '9') {
                sb.append(bn[c - '0']);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private String categoryLabel(String category) {
        if (CAT_INSTRUMENT.equals(category)) {
            return getString(R.string.seed_filter_instruments);
        } else if (CAT_SEED.equals(category)) {
            return getString(R.string.seed_filter_seeds);
        } else {
            return getString(R.string.seed_filter_saplings);
        }
    }

    private void showProductDetailSheet(@NonNull StoreProduct item) {
        BottomSheetDialog dialog = new BottomSheetDialog(this);
        BottomSheetStoreProductDetailBinding sheetBinding =
                BottomSheetStoreProductDetailBinding.inflate(getLayoutInflater());
        dialog.setContentView(sheetBinding.getRoot());

        Glide.with(this)
                .load(item.imageResId)
                .centerCrop()
                .into(sheetBinding.imgDetailPhoto);

        sheetBinding.tvDetailCategory.setText(categoryLabel(item.category));
        sheetBinding.tvDetailRating.setText(formatRating(item.rating));
        sheetBinding.tvDetailTitle.setText(isBn ? item.nameBn : item.nameEn);
        sheetBinding.tvDetailPrice.setText(formatPrice(item.priceBdt));
        sheetBinding.tvDetailSpec.setText(isBn ? item.specBn : item.specEn);
        sheetBinding.tvDetailDescription.setText(isBn ? item.descBn : item.descEn);
        sheetBinding.tvDetailHighlights.setText(isBn ? item.highlightsBn : item.highlightsEn);

        dialog.show();
    }

    private static class StoreProduct {
        final String id;
        final String category;
        @DrawableRes final int imageResId;
        final String nameBn;
        final String nameEn;
        final String specBn;
        final String specEn;
        final int priceBdt;
        final String rating;
        final String descBn;
        final String descEn;
        final String highlightsBn;
        final String highlightsEn;

        StoreProduct(String id, String category, @DrawableRes int imageResId,
                     String nameBn, String nameEn, String specBn, String specEn,
                     int priceBdt, String rating,
                     String descBn, String descEn, String highlightsBn, String highlightsEn) {
            this.id = id;
            this.category = category;
            this.imageResId = imageResId;
            this.nameBn = nameBn;
            this.nameEn = nameEn;
            this.specBn = specBn;
            this.specEn = specEn;
            this.priceBdt = priceBdt;
            this.rating = rating;
            this.descBn = descBn;
            this.descEn = descEn;
            this.highlightsBn = highlightsBn;
            this.highlightsEn = highlightsEn;
        }
    }

    private class StoreProductAdapter extends RecyclerView.Adapter<StoreProductAdapter.Holder> {

        @NonNull
        @Override
        public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            ItemSeedNurseryProductBinding itemBinding = ItemSeedNurseryProductBinding.inflate(
                    LayoutInflater.from(parent.getContext()), parent, false);
            return new Holder(itemBinding);
        }

        @Override
        public void onBindViewHolder(@NonNull Holder holder, int position) {
            StoreProduct item = visibleCatalog.get(position);
            String title = isBn ? item.nameBn : item.nameEn;

            holder.b.tvProductCategory.setText(categoryLabel(item.category));
            holder.b.tvProductTitle.setText(title);
            holder.b.tvProductSpec.setText(isBn ? item.specBn : item.specEn);
            holder.b.tvProductPrice.setText(formatPrice(item.priceBdt));
            holder.b.tvProductRating.setText(formatRating(item.rating));
            holder.b.imgProductPhoto.setContentDescription(title);

            Glide.with(holder.b.imgProductPhoto)
                    .load(item.imageResId)
                    .centerCrop()
                    .into(holder.b.imgProductPhoto);

            holder.b.cardStoreProduct.setOnClickListener(v -> showProductDetailSheet(item));
        }

        @Override
        public int getItemCount() {
            return visibleCatalog.size();
        }

        class Holder extends RecyclerView.ViewHolder {
            final ItemSeedNurseryProductBinding b;

            Holder(@NonNull ItemSeedNurseryProductBinding binding) {
                super(binding.getRoot());
                this.b = binding;
            }
        }
    }

    private static class GridSpacingDecoration extends RecyclerView.ItemDecoration {
        private final int spanCount;
        private final int spacing;

        GridSpacingDecoration(int spanCount, int spacing) {
            this.spanCount = spanCount;
            this.spacing = spacing;
        }

        @Override
        public void getItemOffsets(@NonNull Rect outRect, @NonNull View view,
                                   @NonNull RecyclerView parent, @NonNull RecyclerView.State state) {
            int position = parent.getChildAdapterPosition(view);
            if (position == RecyclerView.NO_POSITION) return;
            int column = position % spanCount;

            outRect.left = column * spacing / spanCount;
            outRect.right = spacing - (column + 1) * spacing / spanCount;
            if (position >= spanCount) {
                outRect.top = spacing;
            }
        }
    }
}
