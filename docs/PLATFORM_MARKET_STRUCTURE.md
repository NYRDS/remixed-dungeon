# Platform and Market Separation in Remixed Dungeon

## Overview

Remixed Dungeon implements a sophisticated platform and market separation architecture that allows the game to target multiple platforms (Android, Desktop, Web) and distribution channels (Google Play, F-Droid, ruStore, etc.) while sharing the majority of core game logic. This architecture is built on a platform abstraction layer that cleanly separates platform-specific implementations from the core game code.

## Platform Architecture

### 1. Multi-Module Structure

The project is organized into distinct modules for each platform:

1. **RemixedDungeon** - Android application module
2. **RemixedDungeonDesktop** - Desktop application module using LibGDX
3. **RemixedDungeonHtml** - Web application module using TeaVM (active port, see `HTML_PORT_PLAN.md`)
4. **RemixedDungeonHeadless** - Headless runtime module (`HeadlessLauncher`) sharing core sources

### 2. Platform Abstraction Layer

The platform abstraction is implemented through:
- Common interfaces and base classes that define contracts for platform-specific functionality
- Platform-specific implementations that fulfill these contracts
- Build system integration that includes appropriate implementations at build time

## Market Separation

### Android Market Flavors

The Android module uses Gradle product flavors to support different markets:

#### Flavor Dimensions
- **platform**: `android` (currently the only platform flavor)
- **market**: `googlePlay`, `fdroid`, `ruStore`, `huawei` (partially implemented but commented out)

#### Market Implementations

1. **Google Play**
   - Includes Google Play Services, Firebase Analytics, and Crashlytics
   - Integrates with Google AdMob for advertising
   - Full analytics and crash reporting capabilities
   - Billing through Google Play Billing Library

2. **F-Droid**
   - Completely free of proprietary dependencies
   - No analytics or crash reporting
   - Stub implementations for all market-specific services
   - Compatible with F-Droid's inclusion requirements

3. **ruStore**
   - Uses Yandex Mobile Ads (8.5.0) with the myTarget mediation adapter
   - Payments go through the ruStore Pay SDK (`ru.rustore.sdk:pay`, BOM 2026.10.01); the legacy `billingclient` is no longer used
   - Empty `EventCollector` stub (no analytics backend)
   - Russian market specific features

4. **Huawei** (Partially implemented but commented out)
   - Uses Huawei HMS services (implementation available but currently commented out)
   - Huawei AppGallery specific features
   - Currently commented out in build configuration

### Desktop Market Flavors

The desktop module uses source set organization for market separation:

1. **market_none** - Active desktop source set included in `sourceSets.main` (`src/market_none/java`)
2. **market_vkplay** - VK Play helper source tree (`src/market_vkplay/java`: Iap, Ads, MarketApp). The generated `BuildConfig.FLAVOR_market` defaults to `vkplay` (overridable with `-Pflavor_market`), while the default `sourceSets.main` srcDirs include only `src/market_none/java`

### Web Market Flavors

The web module currently uses:
1. **market_none** - Basic web implementation without market-specific features (`src/market_none/java`)

## Key Platform Abstraction Components

### EventCollector
This is the most prominent example of market separation. Each market has its own implementation:

1. **Google Play**: Full Firebase integration with analytics, crash reporting, and event tracking
2. **F-Droid**: Empty stub implementation with no tracking capabilities (counted-event thresholds are kept locally in Preferences)
3. **ruStore**: Empty stub implementation (no analytics backend)
4. **Desktop / Headless**: Stub with no analytics; exception logging goes to stderr and `GLog`
5. **Web**: Console-based logging implementation (`System.out` / `System.err`)

### Build Configuration

Each platform has distinct build configurations:

#### Android
- Uses Gradle product flavors for market separation
- Flavor-specific dependencies in build.gradle
- Conditional plugin application based on selected flavor

#### Desktop
- Uses Gradle source sets for platform and market separation
- All dependencies included in single build configuration
- Custom tasks for packaging platform-specific distributions

#### Web
- Uses the TeaVM Gradle plugin (0.15.0) for Java-to-JavaScript compilation
- Source set organization for platform-specific implementations (shares the LibGDX backend sources with desktop, with HTML shadows and exclusions)
- Active work in progress; see `HTML_PORT_PLAN.md` for current status

## Implementation Patterns

### 1. Interface-Based Abstraction
Most platform-specific functionality is abstracted through interfaces or base classes that are implemented differently on each platform.

### 2. Static Method Abstraction
Many platform services are implemented as static methods that delegate to platform-specific implementations.

### 3. Flavor-Specific Implementations
Android uses Gradle flavors to provide different implementations of the same classes for different distribution channels.

### 4. Source Set Organization
Desktop and Web platforms use source set organization to include platform-specific code.

## Build System Configuration

### Android Build Variants
The Android module supports multiple build variants combining platform and market flavors:
- androidGooglePlayDebug/Release
- androidFdroidDebug/Release
- androidRuStoreDebug/Release

### Desktop Packaging
The desktop module includes custom packaging tasks for different platforms:
- Linux (packageLinuxX64)
- macOS (packageMacM1)
- Windows (packageWinX64)

### Web Compilation
The web module uses TeaVM (0.15.0) for Java-to-JavaScript compilation. The build compiles and boots in a desktop browser as of the 2026-12-27 QA round; the mobile-device target is still in progress (see `HTML_PORT_PLAN.md`).

## Benefits of This Architecture

1. **Code Reuse**: The majority of game logic is shared across platforms
2. **Maintainability**: Changes to core game logic only need to be made once
3. **Consistency**: Ensures consistent behavior across platforms
4. **Flexibility**: Easy to add new platforms or modify existing platform implementations
5. **Compliance**: Allows meeting distribution requirements for different markets (e.g., F-Droid's no-proprietary-dependencies rule)
6. **Testing**: Core game logic can be tested independently of platform-specific code

## Current Status

### Web Platform
The web platform using TeaVM is under active development. The 2026-12-27 QA round fixed the compile break; the build/boot path is green on desktop browsers (`python3 RemixedDungeonHtml/make_webapp.py --skip-build`, then `python3 RemixedDungeonHtml/serve.py --port 8081`). Mobile-browser playability remains the open goal; see `HTML_PORT_PLAN.md` for the current state.

### Huawei Support
Huawei market support was partially implemented but is currently commented out in the build configuration.