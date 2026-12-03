# React Native example

`App.tsx` is the whole app. To run it, make a React Native app and use this file:

```bash
npx @react-native-community/cli@latest init NiioExample
cd NiioExample
npm install ../react-native        # this package, from the repo
cp ../react-native/example/App.tsx App.tsx
# android/build.gradle: minSdkVersion = 26
npx react-native run-android
```

CI does the same (see `.github/workflows/build.yml`) and keeps the APK as a build artifact.
