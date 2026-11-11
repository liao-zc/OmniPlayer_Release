# Project delivery rules

- For every task, review code readability in the changed areas: naming, function scope, duplicated logic, error handling, and consistency with the feature boundaries. Record material findings and address defects introduced or exposed by the task.
- Select CI by changed feature. Run the affected feature tests and shared checks. Reuse a previously passed case only when its source and test fingerprints have not changed. Changes to shared code, build logic, CI planning, or module boundaries require the full affected regression set.
- For network playback, a listed episode or an HTTPS URL is not proof of playback. Verify the selected provider, series, and episode identity, resolve the public media address, and require the in-app player to render a video frame and advance playback. Keep VIP, login-gated, and DRM restrictions visible; do not bypass them.
- Unless the user explicitly narrows the delivery scope, synchronize the validated source to GitHub and publish matching Releases in both OmniPlayer and OmniPlayer_Release. Keep the APK bytes and Chinese release notes identical across both repositories.
- Before publishing, verify repository text encoding, README feature descriptions, APK signatures and hashes, and the release notes. Do not publish if a required acceptance test fails or its result is unknown.
