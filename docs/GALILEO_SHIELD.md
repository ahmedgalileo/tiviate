# Galileo Safe IPTV — 1.0.0-alpha01
Experimental branch. NOT a certified family-safe player. No model accuracy or device performance verified.
The default build is always-on, rather than allowing an unprotected mode. Main is unchanged.
For unencrypted single-video MPEG-TS segments: local sampled-frame inference (250 ms interval) with NudeNet v3 320n / ONNX Runtime, minimum 40 seconds from segment receipt to publishing, and dropping detected segments (both audio and video). No raw bytes released through the protected live manifest. Unknown sources, missing model, decoding / inference errors and dead buffers stop the guarded engine; external player, trailer, multiview are blocked in this experimental build.
Limitations: live only; HLS fMP4, encrypted/DRM, separate audio, archive and VOD are intentionally unavailable in protected playback pending integration. No audio speech analysis or kiss detection. No guarantee short scenes will be detected, no protection for other apps, posters, recordings exported outside app, or system-level bypasses. Existing Tiviate category PIN remains; no separate shield PIN or Cairo yet. No automatic blackout replacement — rejected segments are omitted with a discontinuity. Hardware decoder compatibility and TS timestamps require real-device testing.
## Model provisioning
For developer testing, obtain 320n.onnx from upstream release:
https://github.com/notAI-tech/NudeNet/releases/tag/v3.4-weights
Review applicable model/weights license and verify the trusted SHA-256 before placing it at app/src/main/assets/galileo/320n.onnx. If absent, playback fails closed.
Tiviate GPL-3.0: preserve LICENSE and NOTICE. NudeNet repository AGPL-3.0; separate redistribution terms for the trained weights have not been independently confirmed. Do not publish model/APK containing weights until terms and corresponding-source obligations are verified. ONNX Runtime MIT. No weight redistribution is performed by this commit.
## Build
JDK 17 / Android SDK 36. Run ./gradlew :app:assembleDebug. This is a developer test APK, not production. The original upstream player and copyright notices remain in main.
