# مترجم الفيديو أوفلاين (Offline Subtitle Translator)

تطبيق أندرويد مبني بـ **Kotlin + Jetpack Compose** لترجمة الأفلام والفيديوهات الأجنبية من **الإنجليزية إلى العربية** بشكل فوري وأوفلاين بالكامل (بعد تحميل النماذج لمرة واحدة)، عبر نافذة ترجمة عائمة (Floating Overlay) مهيأة لهاتف **Samsung Galaxy A53 5G** (`arm64-v8a`، واجهة One UI، ثقب الكاميرا وشريط الإيماءات).

## المميزات الرئيسية
- **التقاط الصوت الداخلي** عبر `MediaProjection` + `AudioPlaybackCaptureConfiguration` بدون ضوضاء خارجية.
- **خيار بديل عبر الميكروفون** للمواقع المحمية بـ DRM مع تنبيه تلقائي عند الصمت المطوّل.
- **تحويل صوت لنص أوفلاين (STT):** مكتبة `vosk-android 0.3.75` مع `JNA 5.18.1` (متوافق مع محاذاة 16KB على Android 15) وموديل `vosk-model-small-en-us-0.15` (~40MB).
- **ترجمة فورية أوفلاين:** `Google ML Kit On-Device Translation` (`EN → AR`).
- **تكيّف لحظي مع ملء الشاشة بالعرض في Google Chrome:**
  - يكتشف التدوير لحظياً دون إعادة تشغيل الخدمة.
  - يحسب الحدود الآمنة باستخدام `WindowManager.currentWindowMetrics` و`WindowInsets` (`displayCutout` + `systemBars`) مع بديل `DisplayMetrics` لـ API 29.
  - يمركز الشريط بعرض **75%–80%** في الوضع الأفقي بارتفاع افتراضي **`84dp`** عن الحافة السفلية (قابل للتعديل بين `16dp` و`180dp`).
  - يحفظ إحداثيات الوضع الرأسي منفصلة عن الوضع الأفقي في `DataStore`.
- **وضع قفل الشريط وتمرير اللمس (Click-Through):** يفعّل `FLAG_NOT_TOUCHABLE` للتحكم بالفيديو مباشرة مع زر فتح القفل من الإشعار الدائم.
- **بناء مخصص لمعمارية `arm64-v8a`** لتقليل حجم ملف الـ APK.

## البناء السحابي عبر GitHub Actions
يحتوي المشروع على ملف `.github/workflows/build-apk.yml` الذي يقوم تلقائياً عند كل `push` أو تشغيل يدوي (`workflow_dispatch`) بـ:
1. بناء ملف `app/build/outputs/apk/debug/app-debug.apk` باستخدام JDK 17 (Temurin).
2. رفعه كـ **Workflow Artifact**.
3. إرفاقه مباشرة كملف `.apk` قابل للتحميل بضغطة واحدة داخل **GitHub Release** (`latest-debug-apk`).
