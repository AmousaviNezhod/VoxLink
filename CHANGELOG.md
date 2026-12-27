# VoxLink v1.4.0

## نصب

برای نصب تازه **VoxLink-v1.4.0-release-signed.apk** را بگیرید. برای ارتقای نسخه‌های آزمایشی محلی با حفظ تنظیمات، **VoxLink-v1.4.0-debug.apk** را بگیرید. نسخهٔ جاوایی قدیمی گیت‌هاب جدا نصب می‌شود. برای مکالمه روی همهٔ گوشی‌ها همین نسخه را نصب کنید.

## Current release

- Android 7+, ARM64, ARMv7 and x86_64. New package com.aistudio.voxlink.vxcomm, version code 5. Legacy com.example.sample installs separately.
- Independent input and output selectors in the room and settings, headset detection, route recovery and frame counters. Android may couple Bluetooth microphone and output.
- Three-dot member management, mute, kick, room bans, delegated moderation and ownership transfer.
- Local discovery, direct IP join, Opus voice compression, loss recovery, adaptive bitrate and audio processing. Hardware echo and noise processing vary by phone.
- Signed release and debug builds use different keys. Use the same signing track to upgrade. Use a trusted LAN only.

## Earlier Kotlin preview builds

The archive APKs are debug-signed historical binaries, not the Java releases with similar numbers. Source archives on this tag correspond only to v1.4.0.

- 1.3 — Separate audio selectors, accessory detection, audio recovery, diagnostics and member actions in a dialog.
- 1.2 — Room migration, TCP moderation, FEC, voice gain control, background operation and a redesigned radio interface.
- 1.1-preview — Compose onboarding, permission checks, Opus packet layout fixes and room-scoped moderation.

## Verification

APK signatures verified. Native checks passed for wire header sizes, packet reordering, duplicates, FEC lookahead, restart and ring buffer wrap. Release lint was skipped because offline dependencies were unavailable. Real-device duplex audio, Bluetooth routing and ownership migration still need field verification. SHA256SUMS.txt covers all APKs.
