# Platform and Market Structure Diagram

```
Remixed Dungeon Project
├── Core Game Logic (Shared)
│   ├── Game Engine (com.watabou.noosa)
│   ├── Core Game Logic (com.watabou.pixeldungeon)
│   ├── Actors, Items, Levels
│   └── UI Components
│
├── Platform Modules
│   │
│   ├── Android (RemixedDungeon)
│   │   ├── Platform Abstraction Layer
│   │   │   ├── Game Lifecycle (Game.java)
│   │   │   ├── Audio System (MusicManager, Sample)
│   │   │   ├── Storage (FileSystem, Preferences)
│   │   │   ├── Input Handling (Touchscreen)
│   │   │   ├── Concurrency (ConcurrencyProvider)
│   │   │   └── Utilities (PUtil)
│   │   │
│   │   ├── Market Flavors (Product Flavors)
│   │   │   ├── googlePlay
│   │   │   │   ├── Firebase Analytics/Crashlytics
│   │   │   │   ├── Google Play Services
│   │   │   │   ├── AdMob Integration
│   │   │   │   └── Google Play Billing
│   │   │   │
│   │   │   ├── fdroid
│   │   │   │   ├── No proprietary dependencies
│   │   │   │   ├── Stub analytics implementation
│   │   │   │   └── F-Droid compliance
│   │   │   │
│   │   │   ├── ruStore
│   │   │   │   ├── Yandex Mobile Ads
│   │   │   │   ├── ruStore Billing
│   │   │   │   └── Russian market features
│   │   │   │
│   │   │   └── huawei (Commented out)
│   │   │       ├── Huawei HMS Services
│   │   │       └── AppGallery features
│   │   │
│   │   └── Build System
│   │       ├── Flavor dimensions: platform, market
│   │       └── Conditional dependencies
│   │
│   ├── Desktop (RemixedDungeonDesktop)
│   │   ├── Platform Abstraction Layer
│   │   │   ├── LibGDX integration
│   │   │   ├── LWJGL3 backend
│   │   │   └── Cross-platform file I/O
│   │   │
│   │   ├── Market Flavors (Source Sets)
│   │   │   ├── market_none (active srcDirs)
│   │   │   └── market_vkplay (tree exists; FLAVOR_market default)
│   │   │
│   │   └── Build System
│   │       ├── Source set organization
│   │       ├── Custom packaging tasks
│   │       └── Cross-platform distribution
│   │
│   └── Web (RemixedDungeonHtml) [Work in Progress]
│       ├── Platform Abstraction Layer
│       │   ├── TeaVM integration
│       │   ├── LibGDX TeaVM backend
│       │   └── Browser APIs
│       │
│       ├── Market Flavors (Source Sets)
│       │   └── market_none
│       │
│       └── Build System
│           ├── TeaVM plugin
│           └── JavaScript compilation
│
├── Supporting Modules
│   ├── annotation
│   ├── processor
│   ├── json_clone
│   └── GameServices
│
└── Resources
    ├── modding
    ├── TiledMaps
    └── tools
```

## Build Variants Matrix

| Platform | Market | Build Variant | Key Features |
|----------|--------|---------------|--------------|
| Android | googlePlay | androidGooglePlay | Firebase, AdMob, Google Play Billing |
| Android | fdroid | androidFdroid | No analytics, no proprietary deps |
| Android | ruStore | androidRuStore | Yandex Ads, ruStore Billing |
| Android | huawei | androidHuawei | HMS Services (commented out) |
| Desktop | vkplay | desktop | VK Play distribution (`FLAVOR_market` default; active srcDirs use `market_none`) |
| Web | none | html | Browser deployment (active port, WIP) |

## Dependency Management by Market

### Google Play
```
dependencies {
    googlePlayImplementation platform('com.google.firebase:firebase-bom:34.5.0')
    googlePlayImplementation 'com.google.firebase:firebase-analytics'
    googlePlayImplementation 'com.google.firebase:firebase-crashlytics'
    googlePlayImplementation 'com.google.firebase:firebase-perf'
    googlePlayImplementation 'com.google.firebase:firebase-config'
    googlePlayImplementation 'com.google.android.gms:play-services-ads:25.4.0'
    googlePlayImplementation 'com.android.billingclient:billing:8.0.0'
    googlePlayImplementation 'com.appodeal.ads.sdk:core:4.3.0'
    googlePlayImplementation 'com.appodeal.ads.sdk.adapters:admob:25.4.0.0'
    googlePlayImplementation 'com.yandex.android:mobileads:8.5.0'
}
```

### F-Droid
```
dependencies {
    // No proprietary dependencies
    // All market-specific implementations are stubs
}
```

### ruStore
```
dependencies {
    ruStoreImplementation 'com.yandex.android:mobileads:8.5.0'
    ruStoreImplementation 'com.yandex.ads.mediation:mobileads-mytarget:5.51.2.1'
    ruStoreImplementation platform('ru.rustore.sdk:bom:2026.10.01')
    ruStoreImplementation 'ru.rustore.sdk:pay'
}
```

## Platform-Specific Implementation Examples

### EventCollector (Analytics Interface)

1. **Google Play Implementation**: Full Firebase integration
2. **F-Droid Implementation**: Empty stub methods
3. **ruStore Implementation**: Empty stub methods
4. **Desktop / Headless Implementation**: Stub with exception logging to stderr and GLog
5. **Web Implementation**: Console logging only

This structure allows the same core game code to be built for different platforms and markets while meeting the specific requirements of each distribution channel.