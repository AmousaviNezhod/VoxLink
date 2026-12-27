# VoxLink

Offline group voice for Android 7+ over Wi-Fi, Ethernet or a phone hotspot. No account or internet service required. Use a trusted local network. Audio and control traffic are not end-to-end encrypted.

[Download v1.4.0](https://github.com/AmousaviNezhod/VoxLink/releases/tag/v1.4.0) · [Release history](CHANGELOG.md)

## نصب و استفاده

برای نصب جدید فایل **release-signed** را انتخاب کنید. اگر نسخهٔ آزمایشی ۱.۱ تا ۱.۳ همین پروژه روی گوشی نصب است، برای حفظ تنظیمات فایل **debug** را نصب کنید. امضای این دو مسیر متفاوت است. نسخهٔ جاوایی قدیمی گیت‌هاب شناسهٔ دیگری دارد و جداگانه نصب می‌شود.

۱. همهٔ گوشی‌ها را به یک شبکه وصل کنید. دسترسی مستقیم بین دستگاه‌ها باید فعال باشد.

۲. شناسهٔ متفاوت انتخاب کنید و اجازهٔ میکروفون بدهید. برای هندزفری بلوتوث مجوز دستگاه‌های نزدیک را هم بدهید.

۳. یک نفر Create room را بزند. بقیه از Find a room یا IP میزبان وارد شوند. صاحب هات‌اسپات لازم نیست مدیر باشد.

۴. داخل اتاق Input و Output را تنظیم کنید. Auto هندزفری را در اولویت می‌گذارد. برای مدیریت اعضا از سه‌نقطه استفاده کنید. خروج مالک، اتاق را می‌بندد مگر اینکه ابتدا مالکیت را منتقل کند.

## Architecture

Kotlin and Compose handle UI, session state and device routing. C++17 uses Oboe and Opus for 48 kHz mono voice with 20 ms frames. Discovery uses UDP 42888. The host relays audio and room state over UDP 42889. TCP 42890 carries ownership migration and moderation requests. Client isolation or firewalls can block these connections.

Hold the mic for push-to-talk, tap in Open mic mode or select Voice for threshold activation. TX counts encoded frames, RX counts accepted audio packets and Decoded counts successfully decoded received frames. These counters do not prove playback at the speaker. Bluetooth input and output can be coupled by Android.

## Build

Use JDK 17+, Android SDK 36, NDK 28.2.13676358 and CMake 3.31.6. Run `./gradlew :app:assembleDebug` or `gradlew.bat :app:assembleDebug` on Windows. Local signing keys are excluded. For release builds configure KEYSTORE_PATH, STORE_PASSWORD and KEY_PASSWORD with the upload alias and run `./gradlew :app:assembleRelease`.

The portable C++ checks in app/src/test/cpp/radio_check.cpp use the headers in app/src/main/cpp/core. Compile with a C++17 compiler and that include path.

Files in releases/ belong to the legacy Java app. Use GitHub Releases for current APKs.
