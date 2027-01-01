# Signing (read before building a release)

Since 0.26.1 (2027-01-01) the release APK is signed with a rotated
release key. The old fixed debug keystore that used to live at
`app/debug.keystore` was public, so it was retired via an apksigner
signing-certificate lineage: phones with the old build accept the new
key as an in-place update, and afterwards reject old-key-only packages.

Rules for anyone (human or bot) building MollyHub:

- Never commit a keystore, lineage file, or signing password.
  `.gitignore` covers `*.keystore`, `*.jks`, and `lineage`.
- CI builds the release APK unsigned and signs it in
  `.github/workflows/android.yml` with the rotated key + lineage from
  GitHub Actions Secrets: `MOLLYHUB_RELEASE_KEYSTORE_BASE64`,
  `MOLLYHUB_RELEASE_STORE_PASSWORD`, `MOLLYHUB_RELEASE_KEY_ALIAS`,
  `MOLLYHUB_RELEASE_KEY_PASSWORD`, `MOLLYHUB_LINEAGE_BASE64`.
  Signing is v3-only with `--rotation-min-sdk-version 28`.
- Do not sign a release with the old debug key, and do not re-add a
  `signingConfig` pointing at a committed keystore. Molly's phone will
  refuse old-key packages now.
- Debug builds use the local default debug key and do not update over
  the release build.
- The Play AAB still uses the separate `PLAY_UPLOAD_*` secrets.
- New release cert SHA-256:
  `e78d02068ccadb84c53b9484a8dfef892053d0a94a4a1eb279b67e09a1c9af67`
