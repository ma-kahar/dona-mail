# Publishing Dona Mail on Google Play

## 1. Developer account (you)
Register at https://play.google.com/console (one-time fee, identity check).

## 2. Upload key (once)
In PowerShell. It asks you to choose a password; keep it and the .jks file backed up.

```powershell
& (Get-Item "C:\Program Files\Microsoft\jdk-17*\bin\keytool.exe").FullName -genkeypair -v -keystore "$env:USERPROFILE\Android\donamail-upload.jks" -alias upload -keyalg RSA -keysize 4096 -validity 10000
```

Then create `C:\Users\<you>\Android\donamail-keystore.properties` (never commit it):

```
storeFile=C:/Users/<you>/Android/donamail-upload.jks
storePassword=<your password>
keyAlias=upload
keyPassword=<your password>
```

## 3. Build the signed bundle
In the `android` folder, with JAVA_HOME pointing to JDK 17:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:bundleRelease
```

The file is `%USERPROFILE%\Android\build\donamail\app\outputs\bundle\release\app-release.aab`.

## 4. Play Console
- Create the app (free), package `io.github.makahar.donamail`. Keep Play App Signing on.
- Store listing: copy from `play/listing.md`.
- App access: reviewers must be able to sign in. Give them a throwaway mailbox, never a real one.
- Data safety: the developer collects and shares no data.
- Ads: none. Content rating: fill in the questionnaire. Target audience: 18 and over.
- Upload the .aab to a closed test.

## 5. Closed test, then production
A new personal account needs 12 testers opted in for 14 days in a row before it can apply for production.

## Every later release
Raise `versionCode` (and `versionName`) in `app/build.gradle.kts`.

## Before publishing
- Try a real mailbox on a real phone. So far the app has only run on an emulator against a test server.
- The privacy policy link works only once PRIVACY.md is pushed to GitHub.
