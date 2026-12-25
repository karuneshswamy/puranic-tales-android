# PuranicTales Android App

Minimal, watermark-free Kotlin WebView wrapper for:
`https://puranic-tales-analyzer-wvals2vuucsezbsbn7rkgr.streamlit.app`

## Features
- Dark `#0E1117` full-screen theme with no browser chrome or action bar
- JavaScript, DOM Storage, database storage, and mixed content compatibility enabled
- Pull-to-refresh (`SwipeRefreshLayout`) active only at the top of the page
- Wake-up loading overlay (`Waking up PuranicTales…`) and offline retry screen
- Hardware back button history navigation
- File uploads (`onShowFileChooser`, single & multi-file)
- File downloads (`DownloadManager` + `blob:`/`data:` JS bridge for Streamlit download buttons)

## Build APK for Free on GitHub Actions
1. Create a new GitHub repository and push the contents of this `PuranicTalesAndroid/` folder to `main`.
2. Open the repository's **Actions** tab → **Build Android APK**.
3. Wait ~2–3 minutes for the build to finish.
4. Download **`PuranicTales-debug-apk`** and extract `app-debug.apk` onto your Android phone to install.
