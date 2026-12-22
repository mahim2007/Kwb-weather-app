# মেঘদূত AI — ফ্রি Cloudflare Worker সেটআপ গাইড (ফোন থেকেই ৫ মিনিটে)

এই পদ্ধতিতে আপনার **`GEMINI_API_KEY` কখনোই APK ফাইলের ভেতরে থাকবে না**—এটি সম্পূর্ণ নিরাপদভাবে Cloudflare-এর সার্ভারে লুকানো থাকবে। ওয়েবসাইট থেকে যে কেউ APK ডাউনলোড করে ইনস্টল করলেও **App Check 403 এরর ছাড়াই** ১০০% AI কাজ করবে (ফ্রি প্ল্যানেই প্রতিদিন ১,০০,০০০ রিকোয়েস্ট ফ্রি)।

---

## ধাপ ১: Gemini API Key সংগ্রহ করুন (ফ্রি)
1. ফোনের ব্রাউজারে যান: `https://aistudio.google.com/apikey`
2. **Create API Key** বাটনে ট্যাপ করে একটি API Key কপি করে রাখুন।

## ধাপ ২: ফ্রি Cloudflare Worker তৈরি করুন
1. ফোনের ব্রাউজারে যান: `https://dash.cloudflare.com` (নতুন ফ্রি অ্যাকাউন্ট খুলুন বা লগইন করুন)।
2. বাম পাশের মেনু থেকে **Compute (Workers) → Workers & Pages** → **Create** → **Start with Hello World!** নির্বাচন করুন।
3. নাম দিন যেমন `meghdoot-ai-proxy` এবং **Deploy** বাটনে ট্যাপ করুন।

## ধাপ ৩: Worker-এর কোড পেস্ট করুন
1. Deploy হয়ে গেলে **Edit Code** বাটনে ট্যাপ করুন।
2. আগের সব লেখা মুছে ফেলে এই প্রজেক্টের **`cloudflare-worker/worker.js`** ফাইলের পুরো কোড কপি করে পেস্ট করুন।
3. উপরে ডানদিকে **Deploy** বাটনে ট্যাপ করুন।

## ধাপ ৪: Cloudflare-এ গোপন API Key সেট করুন (সবচেয়ে জরুরি)
1. আপনার Worker-এর পেজ থেকে **Settings → Variables and Secrets → + Add** বাটনে ট্যাপ করুন।
2. **Type** দিন **Secret** (যাতে কী-টি এনক্রিপ্টেড ও গোপন থাকে):
   - **Variable name:** `GEMINI_API_KEY`
   - **Value:** ধাপ ১-এ কপি করা আপনার Gemini API Key পেস্ট করুন।
3. *(ঐচ্ছিক অতিরিক্ত নিরাপত্তা)* চাইলে আরেকটি Secret যোগ করুন:
   - **Variable name:** `APP_PROXY_TOKEN`
   - **Value:** আপনার পছন্দমতো যেকোনো গোপন পাসওয়ার্ড (যেমন `meghdoot-kaktarua-9942`)
4. **Deploy / Save** বাটনে ট্যাপ করুন।
5. এবার Worker-এর পেজের উপরে থাকা URL-টি কপি করুন (যেমন `https://meghdoot-ai-proxy.yourname.workers.dev`)। ব্রাউজারে ওই লিংকটি খুললে `{"service":"Meghdoot AI Proxy","status":"ready"...}` লেখা দেখতে পাবেন।

## ধাপ ৫: মেঘদূত অ্যাপে Worker URL যুক্ত করে APK তৈরি করুন
1. AI Studio-এর **Secrets** প্যানেলে নিচের ভেরিয়েবলটি যোগ করুন:
   - `MEGHDOOT_PROXY_URL` = আপনার কপি করা Worker URL (যেমন `https://meghdoot-ai-proxy.yourname.workers.dev`)
   - *(যদি ধাপ ৪-এ `APP_PROXY_TOKEN` দিয়ে থাকেন)* `MEGHDOOT_PROXY_TOKEN` = ওই একই পাসওয়ার্ড
2. এরপর আমাকে বলুন **"নতুন Release APK বানিয়ে দিন"** — আমি সাথে সাথেই আপনার ওয়েবসাইটে আপলোডের জন্য চূড়ান্ত `app-release.apk` তৈরি করে দেব!
