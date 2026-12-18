# PkLauncher

PkLauncher is a Kotlin Android app for installing and updating PixelKarma apps on GrapheneOS and other Android devices running Android 10 or later. It uses Material 3 and pulls APKs from GitHub Releases. The catalog includes PicPop, Launcher, Nearby, Vectrox, PkCamera, and PkLauncher itself.

Get the APK from [GitHub Releases](https://github.com/pixelkarma/PkLauncher/releases/latest). In PkLauncher, tap **Download**, then **Install**. Android handles installation and may ask you to allow installs from PkLauncher.

## Catalog

[catalog.json](catalog.json) is bundled with the app. PkLauncher also checks the copy on GitHub, so catalog edits can reach users without a new launcher release. Each app supplies one signed APK per stable GitHub Release and a root `VERSION` file at its release tag. The catalog entry identifies its package and tells PkLauncher how to read that version.

## Build and release

Use JDK 17 and Android SDK 35 with Build Tools 35.0.0.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest
./release.sh --dry-run
```

[VERSION](VERSION) sets the app version and release tag. Use `./release.sh --bump-only` for a patch release, then commit the changes on `main`. To publish, sign in with `gh auth login`, set `PKLAUNCHER_KEYSTORE` and `PKLAUNCHER_KEYSTORE_PASSWORD_FILE`, then run `./release.sh`. Use `./release.sh --build-only` to create the signed APK locally.

Keep the release keystore and its password outside the repo and reuse the same key for every release. The default key alias is `pklauncher`. Once GitHub lists the new release and its APK as latest, the script removes older stable GitHub releases and their assets. Git tags are kept. If publishing or cleanup is interrupted, rerun from the same release commit.

## License

See the [PkLauncher Independent Implementation License](LICENSE.md), adapted from PicPop.
