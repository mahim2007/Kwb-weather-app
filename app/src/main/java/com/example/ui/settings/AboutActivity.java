package com.example.ui.settings;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import androidx.appcompat.app.AppCompatActivity;

import com.example.BuildConfig;
import com.example.data.prefs.PreferencesManager;
import com.example.databinding.ActivityAboutBinding;
import com.example.ui.common.UiInsetsHelper;

public class AboutActivity extends AppCompatActivity {

    private static final String KAKTARUA_WEBSITE = "https://kaktarua.org";
    private static final String KAKTARUA_EMAIL = "kaktarua.bangladesh@gmail.com";
    private static final String KAKTARUA_PHONE = "+8801555115577";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ActivityAboutBinding binding = ActivityAboutBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiInsetsHelper.enableAndApplyInsets(this, binding.rootLayout);

        binding.toolbar.setNavigationOnClickListener(v -> finish());

        boolean isBn = new PreferencesManager(this).isBengali();
        binding.tvAboutVersion.setText((isBn ? "সংস্করণ: " : "Version: ") + BuildConfig.VERSION_NAME);

        if (isBn) {
            binding.tvKaktaruaTitle.setText("কাকতাড়ুয়া ওয়েদারবার্ড সম্পর্কে");
            binding.tvKaktaruaBody.setText(
                    "কাকতাড়ুয়া ওয়েদারবার্ড (Kaktarua WeatherBird) একটি বেসরকারি আবহাওয়া সংস্থা ও প্রযুক্তিনির্ভর প্ল্যাটফর্ম, যা নির্ভুল আবহাওয়া পূর্বাভাস, দুর্যোগ সতর্কতা ও আধুনিক কৃষি সমাধানের মাধ্যমে সাধারণ মানুষ ও কৃষকদের ক্ষমতায়ন করে।\n\n"
                    + "আমাদের লক্ষ্য (Vision):\n"
                    + "সারাদেশের মানুষ ও কৃষকদের কাছে সহজ ভাষায় নির্ভরযোগ্য আবহাওয়া ও জলবায়ুর তথ্য পৌঁছে দেওয়া, যাতে দৈনন্দিন জীবন ও কৃষিকাজে ঝুঁকি কমানো যায়।\n\n"
                    + "মূল কার্যক্রমসমূহ:\n"
                    + "• বাংলাদেশের প্রতিটি অঞ্চলের ঘণ্টাভিত্তিক ও ৭–১৪ দিনের আবহাওয়া পূর্বাভাস এবং লাইভ AI বিশ্লেষণ।\n"
                    + "• ঝড়, কালবৈশাখী, ভারী বৃষ্টি, ঘন কুয়াশা ও শৈত্যপ্রবাহের সময়োপযোগী সতর্কতা প্রদান।\n"
                    + "• KWB Weather Models-এর মাধ্যমে সরাসরি রাডার, স্যাটেলাইট, বাতাস ও বায়ুমণ্ডলীয় মডেল পর্যবেক্ষণ।\n"
                    + "• কৃষি আবহাওয়া পরামর্শ, বীজ ও নার্সারি স্টোর এবং কমিউনিটি পর্যবেক্ষণ প্ল্যাটফর্ম।"
            );

            binding.tvContactTitle.setText("যোগাযোগ ও অফিসিয়াল ওয়েবসাইট");
            binding.tvContactDetails.setText(
                    "সংস্থা: কাকতাড়ুয়া ওয়েদারবার্ড\n"
                    + "ওয়েবসাইট: https://kaktarua.org\n"
                    + "ইমেইল: " + KAKTARUA_EMAIL + "\n"
                    + "ফোন: " + KAKTARUA_PHONE
            );

            binding.tvAboutBody.setText(
                    "কাকতাড়ুয়া (Kaktarua) হলো কাকতাড়ুয়া ওয়েদারবার্ড-এর নিজস্ব অ্যান্ড্রয়েড আবহাওয়া অ্যাপ — যেখানে নির্ভুল আবহাওয়া পূর্বাভাস, রেকর্ড বিশ্লেষণ, AI আবহাওয়া সারসংক্ষেপ, রাডার ও স্যাটেলাইট ম্যাপ, প্রতি ঘণ্টার নোটিফিকেশন, হোম স্ক্রিন উইজেট ও কৃষি সেবা একসাথে পাওয়া যায়।\n\n"
                    + "আবহাওয়া নেটওয়ার্ক ও সেবা:\n"
                    + "• পূর্বাভাস, বায়ু মান ও আবহাওয়া রেকর্ড: কাকতাড়ুয়া ওয়েদারবার্ড আবহাওয়া নেটওয়ার্ক\n"
                    + "• আবহাওয়া বুলেটিন, সতর্কতা ও কমিউনিটি রিপোর্ট: কাকতাড়ুয়া ওয়েদারবার্ড ক্লাউড\n\n"
                    + "নিরাপত্তা ও স্বচ্ছতা:\n"
                    + "• স্বয়ংক্রিয় পূর্বাভাস ও কাকতাড়ুয়া ওয়েদারবার্ড আবহাওয়াবিদ বুলেটিন আলাদাভাবে চিহ্নিত থাকে।\n"
                    + "• বড় ধরনের ঘূর্ণিঝড় বা দুর্যোগের ক্ষেত্রে সর্বদা সরকারি দুর্যোগ ব্যবস্থাপনা নির্দেশনা অনুসরণ করুন।"
            );
        } else {
            binding.tvKaktaruaTitle.setText("About Kaktarua WeatherBird");
            binding.tvKaktaruaBody.setText(
                    "Kaktarua WeatherBird is a private meteorological organization and technology-driven platform dedicated to delivering accessible weather forecasting, disaster awareness, and modern agricultural weather solutions for citizens and farmers.\n\n"
                    + "Vision:\n"
                    + "To empower communities and farmers across Bangladesh with timely, understandable weather and climate insights that safeguard daily life and agriculture.\n\n"
                    + "Core Initiatives:\n"
                    + "• Hyperlocal hourly and 7–14 day forecasts with pre-loaded AI weather briefings.\n"
                    + "• Timely advisories for storms, Kalboishakhi, dense fog, cold waves, and heatwaves.\n"
                    + "• Direct radar, satellite, and wind observation via KWB Weather Models.\n"
                    + "• Agriculture weather advisory, Seed & Nursery Store, and WeatherBird community reports."
            );

            binding.tvContactTitle.setText("Official Website & Contact");
            binding.tvContactDetails.setText(
                    "Organization: Kaktarua WeatherBird\n"
                    + "Website: https://kaktarua.org\n"
                    + "Email: " + KAKTARUA_EMAIL + "\n"
                    + "Phone: " + KAKTARUA_PHONE
            );

            binding.tvAboutBody.setText(
                    "Kaktarua (কাকতাড়ুয়া) is the official Android weather app of Kaktarua WeatherBird — bringing together calibrated weather observations, live forecasts, AI weather analysis, radar & satellite maps, hourly quick notifications, home screen widgets, and agricultural services.\n\n"
                    + "Weather Network & Services:\n"
                    + "• Forecasts, Air Quality & Weather Records: Kaktarua WeatherBird Weather Network\n"
                    + "• Meteorologist Bulletins, Alerts & Community Reports: Kaktarua WeatherBird Cloud\n\n"
                    + "Safety & Transparency:\n"
                    + "• Automated forecasts are clearly separated from Kaktarua WeatherBird meteorologist bulletins.\n"
                    + "• For life-threatening cyclones, floods, or severe storms, always follow official government emergency directives."
            );
        }

        binding.btnVisitKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(KAKTARUA_WEBSITE))));

        binding.btnEmailKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + KAKTARUA_EMAIL))));

        binding.btnCallKaktarua.setOnClickListener(v ->
                startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + KAKTARUA_PHONE))));
    }
}
