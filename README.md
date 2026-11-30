# Pouch (Android read-it-later app)

Minimal, compact read-it-later app. No AI, no account, no server-side article processing.

## Build your first APK without Android Studio

1. Create a **new empty GitHub repository** named `pouch` with default branch `main`.
2. Upload the **contents** of this project folder, preserving the directory structure including `.github/workflows/`.
   - The easiest method is to extract this ZIP locally, then use GitHub's **Add file > Upload files** and drag the entire contents/folders into the upload area.
   - If your browser doesn't preserve folders, use GitHub Desktop or the GitHub web editor to create files at their paths.
3. Open your GitHub repository > **Actions** > **Build Pouch APK**. The workflow runs automatically after the push, or choose **Run workflow**.
4. Open the completed workflow > **Artifacts** > `pouch-debug-apk`. Download ZIP, extract `app-debug.apk`, and install it on Android.

This is a **debug APK** for personal testing, not a Play Store release. Android may ask permission to install from your file manager. Future APKs must be signed consistently to install as updates; GitHub-generated debug keystores may differ between builds, so plan a stable signing key before relying on in-place upgrades.

## Use Pouch

- Tap **+ Save** to paste a URL.
- From Chrome or another Android app, use **Share > Pouch**. The link is queued without opening the main app. On the next launch of Pouch, it is loaded and extracted.
- The compact table-style list shows title, website, date, favourite, archive and permanent delete.
- Tap an article to read it. Use **Recapture** to fetch it again.
- Extracted article text/HTML is stored in WebView local storage for offline reading. **Images are referenced from their original websites and are not downloaded for offline use in v1.** Some sites block extraction or require login.

## Change just one HTML file without rebuilding the APK

1. Enable **GitHub Pages** for your `pouch` repository: Settings > Pages > Deploy from branch > `main` > `/ (root)`.
2. Your public HTML should be at `https://YOURUSERNAME.github.io/pouch/index.html` (substitute your actual GitHub username and repository name).
3. Open Pouch > gear icon > paste that full URL into **GitHub Pages update URL** > Save settings.
4. Now edit **only the root `index.html`** in GitHub. Pouch checks it on launch and uses the downloaded version if valid. No APK rebuild is required for these interface updates.
5. The separate `app/src/main/assets/index.html` is the bundled fallback for new installs and remains unchanged until you deliberately rebuild the APK.

**Important:** Only use a Pages site you own and trust. Downloaded HTML executes in the privileged Pouch interface, which can request native article captures. The URL is restricted to HTTPS `*.github.io` hosts, but this is not cryptographic code signing.

The GitHub Actions workflow deliberately **does not rebuild** the APK when only the root `index.html` changes. Editing the bundled asset or Java/native files does trigger an APK build.

## Implementation notes and v1 limitations

- Android 8+ (API 26), Java 17, Android Gradle Plugin 8.7.3, Gradle 8.9.
- Native Android share receiver stores URLs in private preferences; the main app later consumes the queue.
- Separate hidden WebView loads each article and extracts its main DOM content without AI. The reading interface is a local WebView served through WebViewAssetLoader.
- Article data is stored in WebView localStorage, which has a practical size limit. This is a prototype, not a robust large-library database. Permanent delete removes stored article content.
- Sites with anti-bot measures, paywalls, login or complicated dynamic content may fail. No offline image caching or export/backup yet.
- The app's remote HTML update is optional. Without it, the bundled HTML works fully offline for saved text.
- Test the generated APK on your Android phone. This project was prepared without a full Android SDK build/test in this environment.
