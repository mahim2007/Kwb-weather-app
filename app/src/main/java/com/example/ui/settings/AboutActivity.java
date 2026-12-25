package com.example.ui.settings;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatActivity;

import com.example.BuildConfig;
import com.example.R;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityAboutBinding;
import com.example.ui.common.UiInsetsHelper;

public class AboutActivity extends AppCompatActivity {

    private static final String KAKTARUA_WEBSITE = "https://kaktarua.org";
    private static final String KAKTARUA_EMAIL = "kaktarua.bangladesh@gmail.com";
    private static final String KAKTARUA_PHONE = "+8801555115577";

    private ActivityAboutBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAboutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        boolean isBn = new PreferencesManager(this).isBengali();
        binding.toolbar.setTitle(isBn ? "কাকতাড়ুয়া সম্পর্কে" : "About Kaktarua");
        binding.tvAboutVersion.setText((isBn ? "সংস্করণ " : "Version ") + BuildConfig.VERSION_NAME);

        if (isBn) {
            bindBengaliContent();
        } else {
            bindEnglishContent();
        }

        setupAccordion(binding.headerStory, binding.bodyStory, binding.ivStoryChevron);
        setupAccordion(binding.headerMission, binding.bodyMission, binding.ivMissionChevron);
        setupAccordion(binding.headerPhilosophy, binding.bodyPhilosophy, binding.ivPhilosophyChevron);
        setupAccordion(binding.headerFuture, binding.bodyFuture, binding.ivFutureChevron);
        setupAccordion(binding.headerCommitment, binding.bodyCommitment, binding.ivCommitmentChevron);

        binding.btnVisitKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(KAKTARUA_WEBSITE))));

        binding.btnEmailKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + KAKTARUA_EMAIL))));

        binding.btnCallKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + KAKTARUA_PHONE))));
    }

    private void setupAccordion(View header, View body, ImageView chevron) {
        header.setOnClickListener(v -> {
            boolean willExpand = body.getVisibility() != View.VISIBLE;
            body.setVisibility(willExpand ? View.VISIBLE : View.GONE);
            chevron.animate()
                    .rotation(willExpand ? 180f : 0f)
                    .setDuration(180L)
                    .start();
        });
    }

    private void bindBengaliContent() {
        // 1. Hero
        binding.tvHeroBrandName.setText("কাকতাড়ুয়া ওয়েদারবার্ড");
        binding.tvHeroEstBadge.setText("প্রতিষ্ঠিত ২০১৭ • স্বেচ্ছাসেবী ও সামাজিক উদ্যোগ");
        binding.tvHeroHeadline.setText(
                "কাকতাড়ুয়া: বিজ্ঞান, প্রযুক্তি ও মানবিকতার সমন্বয়ে কৃষকের নিরাপদ ভবিষ্যৎ নির্মাণের এক স্বপ্ন"
        );
        binding.tvHeroTagline.setText(
                "Weather Intelligence for Every Farmer, Climate Resilience for Every Community."
        );

        // 2. Lead Quote & Vision
        binding.tvLeadQuote.setText(
                "আমাদের বিশ্বাস, আবহাওয়ার তথ্য শুধু জানার বিষয় নয়, সঠিক সময়ে সঠিক সিদ্ধান্ত নেওয়ার শক্তি। "
                + "আর এই শক্তি বাংলাদেশের প্রতিটি প্রান্তিক কৃষকের হাতে পৌঁছে দেওয়াই কাকতাড়ুয়ার অন্যতম প্রধান অঙ্গীকার।"
        );
        binding.tvVisionLabel.setText("আমাদের মূল লক্ষ্য (Our Vision)");
        binding.tvVisionLead.setText(
                "একটি আবহাওয়া-সচেতন, প্রযুক্তিনির্ভর, জলবায়ু সহনশীল ও কৃষকবান্ধব বাংলাদেশ গড়ে তোলা, "
                + "যেখানে ভৌগোলিক অবস্থান কিংবা আর্থিক সীমাবদ্ধতার কারণে কোনো কৃষক বা প্রান্তিক মানুষ "
                + "প্রয়োজনীয় আবহাওয়া ও জলবায়ু তথ্য থেকে বঞ্চিত হবেন না।"
        );
        binding.tvVisionBody.setText(
                "আমরা এমন একটি ভবিষ্যৎ কল্পনা করি, যেখানে একজন প্রত্যন্ত গ্রামের কৃষকও আধুনিক প্রযুক্তির সহায়তায় "
                + "জানতে পারবেন কখন বীজ বপন করা উপযুক্ত, কখন সেচ দিতে হবে, কখন ফসল কাটতে হবে, কখন ধান শুকাতে হবে "
                + "এবং কখন সম্ভাব্য দুর্যোগের আগে তাঁর ফসল ও সম্পদ নিরাপদ স্থানে সরিয়ে নিতে হবে।\n\n"
                + "আমাদের কাছে প্রযুক্তির প্রকৃত সার্থকতা তখনই, যখন তার সুফল সমাজের সবচেয়ে প্রান্তিক মানুষটির কাছে পৌঁছায়।"
        );

        // 3. Our Journey (Est. 2017)
        binding.tvStoryTitle.setText("আমাদের পথচলা (২০১৭ থেকে)");
        binding.tvStorySubtitle.setText("কৃষকের বাস্তবতা থেকে জন্ম নেওয়া সামাজিক প্ল্যাটফর্ম");
        binding.tvStoryBody.setText(
                "বাংলাদেশ কৃষিপ্রধান দেশ। এ দেশের অর্থনীতি, খাদ্যনিরাপত্তা, গ্রামীণ জীবন ও কোটি মানুষের জীবিকার সঙ্গে "
                + "আবহাওয়া ও জলবায়ুর সম্পর্ক অত্যন্ত গভীর। অথচ আবহাওয়ার পরিবর্তন, আকস্মিক ঝড়, অতিবৃষ্টি, অনাবৃষ্টি, "
                + "শিলাবৃষ্টি, ঘন কুয়াশা কিংবা তাপপ্রবাহের কারণে প্রতিবছর অসংখ্য কৃষক তাঁদের কষ্টার্জিত ফসলের ক্ষতির মুখোমুখি হন।\n\n"
                + "প্রযুক্তির এই যুগেও প্রত্যন্ত অঞ্চলের অনেক কৃষকের কাছে সময়োপযোগী আবহাওয়ার তথ্য, বৈজ্ঞানিক বিশ্লেষণ "
                + "এবং কৃষিকাজের উপযোগী পরামর্শ যথাযথভাবে পৌঁছায় না। এই বাস্তবতা থেকেই কাকতাড়ুয়ার পথচলা।\n\n"
                + "২০১৭ সালে প্রতিষ্ঠিত KAKTARUA WeatherBird একটি স্বেচ্ছাসেবী উদ্যোগ ও সামাজিক সেবামূলক প্ল্যাটফর্ম, "
                + "যার মূল লক্ষ্য আবহাওয়া ও জলবায়ুবিষয়ক বৈজ্ঞানিক তথ্যকে সাধারণ মানুষের জন্য সহজবোধ্য, স্থানীয়ভাবে কার্যকর "
                + "এবং ব্যবহারোপযোগী করে তোলা। জাতীয় ও আন্তর্জাতিক আবহাওয়া তথ্যের উৎস, স্যাটেলাইট, রাডার এবং বিভিন্ন "
                + "আবহাওয়া পর্যবেক্ষণ ও বিশ্লেষণ ব্যবস্থার তথ্য পর্যালোচনা করে কৃষক ও সাধারণ মানুষের কাছে সময়োপযোগী পূর্বাভাস, "
                + "আগাম সতর্কতা এবং প্রয়োজনীয় পরামর্শ পৌঁছে দেওয়ার কাজ করে যাচ্ছে টিম কাকতাড়ুয়া।"
        );

        // 4. Our Mission (10 Pillars)
        binding.tvMissionTitle.setText("আমাদের উদ্দেশ্য (১০টি মূল স্তম্ভ)");
        binding.tvMissionSubtitle.setText("আবহাওয়া, জলবায়ু সহনশীল কৃষি, AI, ন্যায্য বাজার ও তরুণ নেতৃত্ব");
        populatePillars(new String[][]{
                {
                        "১",
                        "কৃষকের দোরগোড়ায় বৈজ্ঞানিক আবহাওয়া তথ্য পৌঁছে দেওয়া",
                        "আধুনিক আবহাওয়া পর্যবেক্ষণ, স্যাটেলাইট, রাডার, বিভিন্ন আন্তর্জাতিক তথ্যভাণ্ডার ও বৈজ্ঞানিক বিশ্লেষণের মাধ্যমে "
                        + "স্থানীয় পর্যায়ে আবহাওয়া পূর্বাভাস এবং আগাম সতর্কবার্তা পৌঁছে দেওয়া। আমাদের উদ্দেশ্য শুধু বৃষ্টি হবে কি না তা জানানো নয়; "
                        + "বরং আবহাওয়ার পরিবর্তনের সঙ্গে কৃষকের করণীয় কী, সেই বিষয়ে কার্যকর পরামর্শ প্রদান করা।"
                },
                {
                        "২",
                        "কৃষিকে জলবায়ু সহনশীল ও প্রযুক্তিনির্ভর করা",
                        "জলবায়ু পরিবর্তনের চ্যালেঞ্জ মোকাবিলায় কৃষকদের বৈজ্ঞানিক ও আধুনিক কৃষিপদ্ধতির সঙ্গে পরিচিত করা। "
                        + "আবহাওয়ার পূর্বাভাসকে কাজে লাগিয়ে বীজ বপন, সার প্রয়োগ, সেচ, ফসল কাটা, মাড়াই, শুকানো ও সংরক্ষণের সিদ্ধান্ত গ্রহণে সহায়তা করা।"
                },
                {
                        "৩",
                        "প্রত্যন্ত অঞ্চলে ডিজিটাল তথ্যপ্রযুক্তির বিস্তার",
                        "গ্রাম ও ইউনিয়ন পর্যায়ে তথ্যপ্রাপ্তির সুযোগ তৈরি করে প্রান্তিক জনগোষ্ঠীকে ডিজিটাল প্রযুক্তির সঙ্গে সম্পৃক্ত করা। "
                        + "ইন্টারনেট ও স্মার্টফোনের সুবিধা ব্যবহার করে কৃষকের কাছে প্রয়োজনীয় তথ্য পৌঁছে দেওয়া এবং ডিজিটাল সাক্ষরতা বাড়ানো।"
                },
                {
                        "৪",
                        "কৃষকের জন্য সমন্বিত ডিজিটাল প্ল্যাটফর্ম তৈরি",
                        "একটি ভার্চুয়াল কৃষি ও আবহাওয়া প্ল্যাটফর্ম গড়ে তোলা, যেখানে আবহাওয়া তথ্য, কৃষি পরামর্শ, ই-লার্নিং, "
                        + "ডিজিটাল মার্কেটপ্লেস এবং আর্থিক প্রযুক্তির সুবিধা একসঙ্গে পাওয়া যাবে।"
                },
                {
                        "৫",
                        "কৃত্রিম বুদ্ধিমত্তা ও আধুনিক প্রযুক্তির ব্যবহার",
                        "Artificial Intelligence (AI), Drone Technology, Satellite Imagery এবং আধুনিক কৃষি পর্যবেক্ষণ প্রযুক্তির মাধ্যমে "
                        + "ফসলের স্বাস্থ্য, রোগবালাই ও কীটপতঙ্গের আক্রমণ পর্যবেক্ষণ এবং কৃষকদের স্থানীয় ভাষায় প্রয়োজনীয় তথ্য ও পরামর্শ প্রদান।"
                },
                {
                        "৬",
                        "কৃষকের ন্যায্য বাজারব্যবস্থা নিশ্চিত করতে সহযোগিতা",
                        "মধ্যস্বত্বভোগীদের ওপর নির্ভরতা কমিয়ে কৃষক ও ক্রেতার মধ্যে সরাসরি যোগাযোগের সুযোগ তৈরির লক্ষ্যে ডিজিটাল মার্কেটপ্লেস "
                        + "প্রতিষ্ঠা করা। একই সঙ্গে কৃষি যন্ত্রপাতি ও প্রয়োজনীয় উপকরণ ভাগাভাগি ব্যবহারের সুযোগ সৃষ্টি করা।"
                },
                {
                        "৭",
                        "মৎস্য ও জলসম্পদ পর্যবেক্ষণ",
                        "আধুনিক প্রযুক্তির সাহায্যে মাছের স্বাস্থ্য, পানির গুণগত মান এবং জলসম্পদের পরিবর্তন পর্যবেক্ষণের মাধ্যমে "
                        + "মৎস্যচাষিদের প্রয়োজনীয় তথ্য ও পরামর্শ প্রদান।"
                },
                {
                        "৮",
                        "গবেষণা ও জ্ঞানভিত্তিক সমাজ প্রতিষ্ঠা",
                        "জাতীয় ও আন্তর্জাতিক আবহাওয়া, কৃষি ও জলবায়ু গবেষকদের সঙ্গে সহযোগিতা গড়ে তোলা। তথ্য আদান-প্রদান, গবেষণার উপাত্ত সরবরাহ "
                        + "এবং জ্ঞান বিনিময়ের মাধ্যমে বাংলাদেশের কৃষি ও আবহাওয়া পূর্বাভাস ব্যবস্থার উন্নয়নে ভূমিকা রাখা।"
                },
                {
                        "৯",
                        "তরুণদের স্বেচ্ছাসেবামূলক কাজে সম্পৃক্ত করা",
                        "দেশের বিভিন্ন অঞ্চল থেকে তরুণদের প্রশিক্ষিত করে স্থানীয় পর্যায়ে আবহাওয়া তথ্য ও আগাম সতর্কতা পৌঁছে দেওয়ার কাজে "
                        + "সম্পৃক্ত করা। তাদের মেধা, প্রযুক্তিগত দক্ষতা ও উদ্ভাবনী শক্তিকে মানবকল্যাণে কাজে লাগানো।"
                },
                {
                        "১০",
                        "সমবায় ও সামাজিক অংশগ্রহণকে উৎসাহিত করা",
                        "কৃষক, তরুণ, গবেষক, উদ্যোক্তা, সামাজিক সংগঠন, সরকারি-বেসরকারি প্রতিষ্ঠান এবং আন্তর্জাতিক উন্নয়ন সহযোগীদের সমন্বয়ে "
                        + "একটি শক্তিশালী কৃষি ও জলবায়ু সহায়তা নেটওয়ার্ক গড়ে তোলা।"
                }
        });

        // 5. Work Philosophy & Impact Story
        binding.tvPhilosophyTitle.setText("আমাদের কাজের দর্শন");
        binding.tvPhilosophySubtitle.setText("পূর্বাভাস থেকে প্রতিরোধ, তথ্য থেকে সিদ্ধান্ত • ২৩ মে ২০২৩");
        binding.tvPhilosophyBody.setText(
                "কাকতাড়ুয়ার কাছে একটি আবহাওয়ার পূর্বাভাসের গুরুত্ব কেবল একটি তথ্য প্রকাশের মধ্যে সীমাবদ্ধ নয়।\n\n"
                + "ধরা যাক, কোনো এলাকায় বিকেলে আকস্মিক ঝড় ও বৃষ্টির সম্ভাবনা রয়েছে। এই তথ্যটি যথাসময়ে কৃষকের কাছে পৌঁছালে "
                + "তিনি তাঁর কাটা ধান নিরাপদ স্থানে সরিয়ে নিতে পারেন। ধান শুকানোর কাজ বন্ধ করতে পারেন। একজন রাইস মিল মালিক "
                + "শ্রমিকদের প্রস্তুত করতে পারেন। একজন সবজি চাষি তাঁর জমির প্রয়োজনীয় সুরক্ষাব্যবস্থা নিতে পারেন। "
                + "অর্থাৎ, একটি সময়োপযোগী তথ্য অনেক মানুষের শ্রম, অর্থ, সম্পদ ও জীবিকা রক্ষায় ভূমিকা রাখতে পারে।"
        );
        binding.tvImpactBadge.setText("বাস্তব দৃষ্টান্ত • ২৩ মে ২০২৩ • ঠাকুরগাঁও ও দিনাজপুর");
        binding.tvImpactBody.setText(
                "২০২৩ সালের ২৩ মে ঠাকুরগাঁও ও দিনাজপুর অঞ্চলে ঝড়ের আগাম সতর্কতা পৌঁছে দেওয়ার একটি ঘটনা কাকতাড়ুয়ার এই দর্শনের "
                + "বাস্তব উদাহরণ। ওই সতর্কতার ভিত্তিতে পীরগঞ্জের একজন অটো রাইস মিল মালিক প্রায় ৪৫০ জন শ্রমিকের সহায়তায় চাতাল থেকে "
                + "ধান সরিয়ে নিতে সক্ষম হয়েছিলেন। এটি আমাদের কাছে শুধু একটি সফল সতর্কবার্তা নয়; বরং মানুষের উপকারে বিজ্ঞান ও প্রযুক্তি "
                + "ব্যবহারের একটি অনুপ্রেরণামূলক দৃষ্টান্ত।"
        );

        // 6. Future We Want to Build
        binding.tvFutureTitle.setText("আমরা যে ভবিষ্যৎ নির্মাণ করতে চাই");
        binding.tvFutureSubtitle.setText("আবহাওয়া অনিশ্চয়তা থেকে মুক্ত প্রযুক্তিনির্ভর বাংলাদেশ");
        binding.tvFutureBody.setText(
                "আমরা এমন একটি বাংলাদেশ দেখতে চাই, যেখানে কৃষক আবহাওয়ার অনিশ্চয়তার কারণে অসহায় হয়ে পড়বেন না:\n\n"
                + "• যেখানে আবহাওয়ার পূর্বাভাস কৃষকের দৈনন্দিন কৃষি পরিকল্পনার অংশ হবে।\n"
                + "• যেখানে প্রযুক্তি শুধু শহরকেন্দ্রিক থাকবে না, পৌঁছে যাবে প্রত্যন্ত গ্রামের কৃষকের হাতে।\n"
                + "• যেখানে কৃষক উৎপাদনের পাশাপাশি বাজারজাতকরণেও প্রযুক্তির সুবিধা পাবেন।\n"
                + "• যেখানে তরুণরা প্রযুক্তি ও স্বেচ্ছাসেবার মাধ্যমে গ্রামীণ উন্নয়নে নেতৃত্ব দেবেন।\n"
                + "• যেখানে গবেষণা, তথ্য ও প্রযুক্তির সমন্বয়ে দুর্যোগের ক্ষয়ক্ষতি কমানো সম্ভব হবে।\n"
                + "• যেখানে কৃষি, মৎস্য, পরিবেশ ও জলবায়ু ব্যবস্থাপনায় একটি সমন্বিত ডিজিটাল ইকোসিস্টেম গড়ে উঠবে।"
        );

        // 7. Our Commitment
        binding.tvCommitmentTitle.setText("আমাদের অঙ্গীকার (Our Commitment)");
        binding.tvCommitmentSubtitle.setText("মানুষের জন্য মানুষের সম্মিলিত প্রচেষ্টার এক স্বপ্ন");
        binding.tvCommitmentBody.setText(
                "কাকতাড়ুয়া কোনো ব্যক্তির একক উদ্যোগ নয়; এটি মানুষের জন্য মানুষের সম্মিলিত প্রচেষ্টার একটি স্বপ্ন।\n\n"
                + "আমরা বিশ্বাস করি, একটি দেশের উন্নয়ন শুধু বড় বড় অবকাঠামো কিংবা প্রযুক্তি স্থাপনের মধ্যে সীমাবদ্ধ নয়। "
                + "প্রকৃত উন্নয়ন তখনই সম্ভব, যখন সেই উন্নয়নের সুফল সমাজের সবচেয়ে অসহায় ও প্রান্তিক মানুষের জীবনেও ইতিবাচক পরিবর্তন নিয়ে আসে।\n\n"
                + "আমাদের পথচলায় প্রয়োজন বিজ্ঞানীদের জ্ঞান, প্রযুক্তিবিদদের দক্ষতা, কৃষিবিদদের অভিজ্ঞতা, তরুণদের উদ্ভাবনী শক্তি, "
                + "স্বেচ্ছাসেবীদের নিষ্ঠা এবং দেশি-বিদেশি উন্নয়ন সহযোগীদের আন্তরিক অংশগ্রহণ।\n\n"
                + "আমরা চাই কাকতাড়ুয়া একটি নির্ভরযোগ্য আবহাওয়া ও কৃষি তথ্যসেবা প্ল্যাটফর্ম হিসেবে বিকশিত হোক এবং "
                + "পর্যায়ক্রমে বাংলাদেশের প্রতিটি কৃষিপ্রধান অঞ্চলে এর কার্যক্রম সম্প্রসারিত হোক।"
        );

        // 8. Closing Motto Banner
        binding.tvClosingDream.setText(
                "আমাদের স্বপ্ন শুধু আবহাওয়ার খবর পৌঁছে দেওয়া নয়; আমাদের স্বপ্ন হলো একটি সতর্ক, সচেতন, "
                + "প্রযুক্তিনির্ভর ও দুর্যোগ মোকাবিলায় সক্ষম কৃষকসমাজ গড়ে তোলা।"
        );
        binding.tvClosingMotto.setText(
                "প্রতিটি কৃষকের হাতে আবহাওয়ার নির্ভরযোগ্য তথ্য, কৃষকের আগাম প্রস্তুতি, সমৃদ্ধ কৃষি ও আগামীর নিরাপত্তা।"
        );
        binding.tvClosingCopyright.setText("© টীম কাকতাড়ুয়া | KAKTARUA WeatherBird");

        // 9. Contact & Safety
        binding.tvContactTitle.setText("যোগাযোগ ও অফিসিয়াল ওয়েবসাইট");
        binding.tvContactDetails.setText(
                "সংস্থা: কাকতাড়ুয়া ওয়েদারবার্ড (KAKTARUA WeatherBird)\n"
                + "কাকতাড়ুয়া ওয়েদারবার্ড ওয়েবসাইট: https://kaktarua.org\n"
                + "অ্যাপ ডাউনলোড: https://kwb.pro.bd\n"
                + "ইমেইল: " + KAKTARUA_EMAIL + "\n"
                + "ফোন: " + KAKTARUA_PHONE
        );
        binding.tvSafetyNote.setText(
                "স্বচ্ছতা ও নিরাপত্তা: স্বয়ংক্রিয় পূর্বাভাস ও কাকতাড়ুয়া ওয়েদারবার্ড আবহাওয়াবিদ বুলেটিন আলাদাভাবে চিহ্নিত থাকে। "
                + "বড় ধরনের ঘূর্ণিঝড় বা দুর্যোগের ক্ষেত্রে সর্বদা সরকারি দুর্যোগ ব্যবস্থাপনা নির্দেশনা অনুসরণ করুন।"
        );
    }

    private void bindEnglishContent() {
        // 1. Hero
        binding.tvHeroBrandName.setText("KAKTARUA WeatherBird");
        binding.tvHeroEstBadge.setText("Est. 2017 • Voluntary & Social Initiative");
        binding.tvHeroHeadline.setText(
                "Kaktarua: A Dream of Building a Safer Future for Farmers Through Science, Technology & Humanity"
        );
        binding.tvHeroTagline.setText(
                "Weather Intelligence for Every Farmer, Climate Resilience for Every Community."
        );

        // 2. Lead Quote & Vision
        binding.tvLeadQuote.setText(
                "We believe weather information is not merely something to know—it is the power to make the right decision "
                + "at the right time. Placing that power into the hands of every marginalized farmer in Bangladesh is one of "
                + "Kaktarua's core commitments."
        );
        binding.tvVisionLabel.setText("Our Vision");
        binding.tvVisionLead.setText(
                "To build a weather-aware, technology-driven, climate-resilient, and farmer-friendly Bangladesh where no farmer "
                + "or marginalized citizen is deprived of essential weather and climate information due to geography or financial limits."
        );
        binding.tvVisionBody.setText(
                "We envision a future where even a farmer in the most remote village can use modern technology to know the right "
                + "time to sow seeds, irrigate fields, harvest crops, dry paddy, and move harvests and assets to safety ahead of "
                + "approaching disasters.\n\n"
                + "To us, technology achieves its true purpose only when its benefits reach the most marginalized person in society."
        );

        // 3. Our Journey
        binding.tvStoryTitle.setText("Our Journey (Since 2017)");
        binding.tvStorySubtitle.setText("A community weather platform born from real farming challenges");
        binding.tvStoryBody.setText(
                "Bangladesh is an agricultural nation where the economy, food security, rural life, and the livelihoods of millions "
                + "are deeply connected to weather and climate. Yet shifting weather patterns, sudden storms, heavy rainfall, drought, "
                + "hailstorms, dense fog, and heatwaves cause countless farmers to suffer severe crop losses every year.\n\n"
                + "Even in this era of technology, timely forecasts, scientific analysis, and actionable farming guidance often fail "
                + "to reach farmers in remote areas. Kaktarua began from this very reality.\n\n"
                + "Founded in 2017, KAKTARUA WeatherBird is a voluntary initiative and social service platform dedicated to making "
                + "scientific weather and climate knowledge easy to understand, locally relevant, and practical for everyday people. "
                + "By analyzing national and international weather observations, satellite, radar, and forecasting systems, Team Kaktarua "
                + "delivers timely forecasts, early warnings, and actionable guidance to farmers and communities across Bangladesh."
        );

        // 4. Our Mission (10 Pillars)
        binding.tvMissionTitle.setText("Our Mission (10 Core Pillars)");
        binding.tvMissionSubtitle.setText("Weather science, resilient farming, AI, fair markets & youth");
        populatePillars(new String[][]{
                {
                        "1",
                        "Delivering Scientific Weather Intelligence to Farmers' Doorsteps",
                        "Providing localized weather forecasts and early warnings through modern observation systems, satellites, radar, "
                        + "international weather archives, and scientific analysis—not only telling whether it will rain, but advising "
                        + "farmers on practical steps to take as conditions change."
                },
                {
                        "2",
                        "Making Agriculture Climate-Resilient & Technology-Driven",
                        "Introducing farmers to modern, scientific agricultural practices to address climate change, using forecasts "
                        + "to guide decisions on sowing, fertilization, irrigation, harvesting, threshing, drying, and storage."
                },
                {
                        "3",
                        "Expanding Digital Access Across Remote Communities",
                        "Creating access to vital information at village and union levels, connecting rural communities with smartphones "
                        + "and internet tools while strengthening digital literacy."
                },
                {
                        "4",
                        "Building an Integrated Digital Platform for Farmers",
                        "Developing a unified virtual agriculture and weather platform bringing together weather intelligence, "
                        + "farming advisory, e-learning, digital marketplaces, and financial technology."
                },
                {
                        "5",
                        "Harnessing AI & Modern Agricultural Technologies",
                        "Leveraging Artificial Intelligence (AI), Drone Technology, Satellite Imagery, and modern crop monitoring to "
                        + "track crop health, diseases, and pests while delivering guidance in local languages."
                },
                {
                        "6",
                        "Supporting Fair & Direct Market Access for Farmers",
                        "Reducing dependence on middlemen through a direct farmer-to-buyer digital marketplace, while also enabling "
                        + "shared access to agricultural machinery and essential farming equipment."
                },
                {
                        "7",
                        "Monitoring Fisheries & Water Resources",
                        "Using modern technology to monitor fish health, water quality, and aquatic changes so fish farmers receive "
                        + "timely, actionable advisories."
                },
                {
                        "8",
                        "Building a Research & Knowledge-Driven Society",
                        "Collaborating with national and international meteorology, agriculture, and climate researchers through data "
                        + "sharing and knowledge exchange to strengthen Bangladesh's forecasting capabilities."
                },
                {
                        "9",
                        "Engaging Youth in Voluntary Community Service",
                        "Training young volunteers nationwide to deliver local weather updates and early warnings, channeling their "
                        + "talent, technical skills, and innovation toward human welfare."
                },
                {
                        "10",
                        "Encouraging Cooperation & Collective Social Action",
                        "Building a strong agriculture and climate support network uniting farmers, youth, researchers, entrepreneurs, "
                        + "social organizations, public-private institutions, and global development partners."
                }
        });

        // 5. Work Philosophy & Impact Story
        binding.tvPhilosophyTitle.setText("Our Philosophy: Forecast to Action");
        binding.tvPhilosophySubtitle.setText("Prevention through timely decisions • May 23, 2023 impact");
        binding.tvPhilosophyBody.setText(
                "For Kaktarua, the value of a weather forecast goes far beyond simply publishing information.\n\n"
                + "Imagine an afternoon sudden storm and rain forecast for a region. When that warning reaches farmers in time, "
                + "they can move harvested paddy to safety and pause drying operations. A rice mill owner can mobilize workers, "
                + "and a vegetable grower can protect crops in the field. One timely piece of information can safeguard the hard "
                + "work, savings, assets, and livelihoods of many families."
        );
        binding.tvImpactBadge.setText("Real-World Impact • May 23, 2023 • Thakurgaon & Dinajpur");
        binding.tvImpactBody.setText(
                "On May 23, 2023, an early storm warning delivered across Thakurgaon and Dinajpur stood as a living example of "
                + "this philosophy. Acting on that alert, an auto rice mill owner in Pirganj mobilized nearly 450 workers to move "
                + "paddy safely off the drying yards before the storm hit—an inspiring testament to science and technology serving humanity."
        );

        // 6. Future We Want to Build
        binding.tvFutureTitle.setText("The Future We Want to Build");
        binding.tvFutureSubtitle.setText("A Bangladesh where farmers never stand helpless before weather");
        binding.tvFutureBody.setText(
                "We envision a Bangladesh where farmers are no longer left vulnerable by weather uncertainty:\n\n"
                + "• Where weather forecasts become part of every farmer's daily agricultural planning.\n"
                + "• Where technology is not confined to cities, but reaches farmers in the most remote villages.\n"
                + "• Where farmers benefit from technology in both crop production and fair marketing.\n"
                + "• Where young people lead rural progress through technology and volunteerism.\n"
                + "• Where research, data, and innovation work together to minimize disaster losses.\n"
                + "• Where an integrated digital ecosystem thrives across agriculture, fisheries, environment, and climate care."
        );

        // 7. Our Commitment
        binding.tvCommitmentTitle.setText("Our Commitment");
        binding.tvCommitmentSubtitle.setText("A collective dream built by people, for people");
        binding.tvCommitmentBody.setText(
                "Kaktarua is not the effort of any single individual; it is a collective dream built by people, for people.\n\n"
                + "We believe national progress is not measured solely by large infrastructure or technology deployments. "
                + "True progress happens only when its benefits bring positive change to the lives of society's most vulnerable "
                + "and marginalized communities.\n\n"
                + "Our journey thrives on the knowledge of scientists, the skill of technologists, the experience of agronomists, "
                + "the creativity of youth, the dedication of volunteers, and the heartfelt partnership of national and international "
                + "development allies.\n\n"
                + "We strive to grow Kaktarua into a trusted weather and agricultural intelligence platform expanding step by step "
                + "across every agricultural region of Bangladesh."
        );

        // 8. Closing Motto Banner
        binding.tvClosingDream.setText(
                "Our dream is not merely to deliver weather news—our dream is to nurture an alert, informed, "
                + "technology-empowered, and disaster-resilient farming community."
        );
        binding.tvClosingMotto.setText(
                "Reliable weather intelligence in every farmer's hands—early preparedness, prosperous agriculture, and a safer tomorrow."
        );
        binding.tvClosingCopyright.setText("© Team Kaktarua | KAKTARUA WeatherBird");

        // 9. Contact & Safety
        binding.tvContactTitle.setText("Official Website & Contact");
        binding.tvContactDetails.setText(
                "Organization: KAKTARUA WeatherBird\n"
                + "Kaktarua WeatherBird Website: https://kaktarua.org\n"
                + "App Download: https://kwb.pro.bd\n"
                + "Email: " + KAKTARUA_EMAIL + "\n"
                + "Phone: " + KAKTARUA_PHONE
        );
        binding.tvSafetyNote.setText(
                "Safety & Transparency: Automated forecasts are clearly separated from Kaktarua WeatherBird meteorologist bulletins. "
                + "For severe cyclones or life-threatening disasters, always follow official government emergency directives."
        );
    }

    private void populatePillars(String[][] pillars) {
        LinearLayout container = binding.containerMissionPillars;
        container.removeAllViews();
        LayoutInflater inflater = LayoutInflater.from(this);
        for (int i = 0; i < pillars.length; i++) {
            View item = inflater.inflate(R.layout.item_about_pillar, container, false);
            TextView tvNum = item.findViewById(R.id.tv_pillar_number);
            TextView tvTitle = item.findViewById(R.id.tv_pillar_title);
            TextView tvDesc = item.findViewById(R.id.tv_pillar_desc);
            tvNum.setText(pillars[i][0]);
            tvTitle.setText(pillars[i][1]);
            tvDesc.setText(pillars[i][2]);
            container.addView(item);

            if (i < pillars.length - 1) {
                View divider = new View(this);
                int dividerPx = Math.max(1, Math.round(getResources().getDisplayMetrics().density));
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dividerPx
                );
                divider.setLayoutParams(params);
                divider.setBackgroundColor(getColor(R.color.home_vertical_divider));
                container.addView(divider);
            }
        }
    }
}
