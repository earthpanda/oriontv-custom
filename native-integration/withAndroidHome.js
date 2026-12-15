const fs = require("node:fs");
const path = require("node:path");
const {
  withAndroidManifest, withAppBuildGradle, withDangerousMod, withMainActivity,
  withMainApplication, withProjectBuildGradle, withSettingsGradle,
} = require("expo/config-plugins");

const protocol = "com.gentv.tv.home.";

module.exports = function withAndroidHome(config) {
  config = withProjectBuildGradle(config, (mod) => {
    mod.modResults.contents = mod.modResults.contents.replace(
      'ndkVersion = "26.1.10909125"',
      'ndkVersion = findProperty("orion.ndkVersion") ?: "26.1.10909125"',
    );
    return mod;
  });
  config = withSettingsGradle(config, (mod) => {
    if (!mod.modResults.contents.includes("include ':app-updater'")) {
      mod.modResults.contents += "\ninclude ':app-updater'\n";
    }
    return mod;
  });
  config = withAppBuildGradle(config, (mod) => {
    const marker = "dependencies {";
    if (!mod.modResults.contents.includes(marker)) throw new Error("Android dependencies block is missing");
    if (mod.modResults.contents.includes("implementation project(':app-updater')")) return mod;
    mod.modResults.contents = mod.modResults.contents.replace(marker, marker
      + "\n    implementation project(':app-updater')"
      + "\n    implementation 'org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0'"
      + "\n    implementation 'com.squareup.okhttp3:okhttp:4.12.0'");
    mod.modResults.contents += `

def suppliedSigning = System.getenv("ORIONTV_SIGNING_PROPERTIES")
if (System.getenv("ORIONTV_UNSIGNED") == "true") {
    android.buildTypes.release.signingConfig = null
} else if (suppliedSigning) {
    def props = new Properties()
    def descriptor = file(suppliedSigning)
    descriptor.withInputStream { props.load(it) }
    def signing = android.signingConfigs.create("localDistribution")
    signing.storeFile = new File(descriptor.parentFile, props.getProperty("storeFile"))
    signing.storePassword = props.getProperty("storePassword")
    signing.keyAlias = props.getProperty("keyAlias")
    signing.keyPassword = props.getProperty("keyPassword")
    android.buildTypes.debug.signingConfig = signing
    android.buildTypes.release.signingConfig = signing
}
`;
    return mod;
  });
  config = withMainApplication(config, (mod) => {
    const app = mod.modResults;
    const marker = "return PackageList(this).packages";
    if (!app.contents.includes(marker)) throw new Error("React package list is missing");
    if (!app.contents.includes("add(HomeUpdatePackage())")) {
      app.contents = app.contents.replace(marker, marker + ".apply { add(HomeUpdatePackage()) }");
    }
    return mod;
  });
  config = withAndroidManifest(config, (mod) => {
    const app = mod.modResults.manifest.application[0];
    const launcher = app.activity.find(({ $ }) => $["android:name"] === ".MainActivity");
    if (!launcher) throw new Error("Android launcher activity is missing");
    app.$["android:usesCleartextTraffic"] = "true";
    launcher["meta-data"] = (launcher["meta-data"] ?? [])
      .filter(({ $ }) => !["PROTOCOL_MAJOR", "CONTENT_SERVICE", "DEFAULT_GRID"]
        .some(key => $["android:name"] === protocol + key));
    launcher["meta-data"].push(
      { $: { "android:name": protocol + "PROTOCOL_MAJOR", "android:value": "1" } },
      { $: { "android:name": protocol + "CONTENT_SERVICE", "android:value": ".HomeContentService" } },
      { $: { "android:name": protocol + "DEFAULT_GRID", "android:resource": "@xml/home_grid" } },
    );
    app.service = (app.service ?? []).filter(({ $ }) => $["android:name"] !== ".HomeContentService");
    app.service.push({
      $: { "android:name": ".HomeContentService", "android:exported": "true" },
      "intent-filter": [{ action: [{ $: { "android:name": protocol + "BIND_CONTENT" } }] }],
    });
    app.provider = (app.provider ?? []).filter(({ $ }) => $["android:name"] !== ".HomeCoverProvider");
    app.provider.push({ $: {
      "android:name": ".HomeCoverProvider",
      "android:authorities": "${applicationId}.homeimages",
      "android:exported": "true",
    } });
    return mod;
  });

  config = withMainActivity(config, (mod) => {
    const activity = mod.modResults;
    if (activity.language !== "kt") throw new Error("Expected Kotlin MainActivity");
    const initial = "override fun onCreate(savedInstanceState: Bundle?) {";
    if (activity.contents.includes("HomeRoutes.resolve(this, intent)")) return mod;
    if (!activity.contents.includes(initial) || activity.contents.includes("override fun onNewIntent")) {
      throw new Error("Review the Android launcher intent hooks before prebuilding");
    }
    activity.contents = activity.contents.replace(initial, initial + "\n    setIntent(HomeRoutes.resolve(this, intent))");
    const start = activity.contents.indexOf(" : ReactActivity() {");
    if (start < 0) throw new Error("ReactActivity declaration is missing");
    activity.contents = activity.contents.replace(" : ReactActivity() {", ` : ReactActivity() {
  override fun onNewIntent(intent: android.content.Intent) {
    val routed = HomeRoutes.resolve(this, intent)
    setIntent(routed)
    super.onNewIntent(routed)
  }
`);
    return mod;
  });

  return withDangerousMod(config, ["android", (mod) => {
    const androidRoot = mod.modRequest.platformProjectRoot;
    const wrapper = path.join(androidRoot, "gradle", "wrapper", "gradle-wrapper.properties");
    const wrapperProperties = fs.readFileSync(wrapper, "utf8");
    const gradle88 = /^distributionUrl=.*\/gradle-8\.8-(?:all|bin)\.zip\r?$/m;
    if (gradle88.test(wrapperProperties)) {
      const updated = wrapperProperties
        .replace(gradle88, "distributionUrl=https://mirrors.cloud.tencent.com/gradle/gradle-8.8-all.zip")
        .replace(/^distributionSha256Sum=.*\r?\n/m, "")
        .replace(/^networkTimeout=.*\r?\n/m, "");
      fs.writeFileSync(wrapper, updated.trimEnd()
        + "\ndistributionSha256Sum=f8b4f4772d302c8ff580bc40d0f56e715de69b163546944f787c87abf209c961"
        + "\nnetworkTimeout=120000\n");
    }
    const src = path.join(androidRoot, "app", "src", "main");
    fs.cpSync(path.join(__dirname, "src"), src, { recursive: true });
    const module = path.join(androidRoot, "app-updater");
    fs.mkdirSync(module, { recursive: true });
    fs.copyFileSync(path.join(__dirname, "app-updater", "build.gradle.kts"), path.join(module, "build.gradle.kts"));
    fs.cpSync(path.join(__dirname, "app-updater", "src"), path.join(module, "src"), { recursive: true });
    return mod;
  }]);
};
