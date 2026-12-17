# Fluid Motion (One UI 8.5 / Tab S9)

LSPosed/Xposed module (`dev.flexy.fluidmotion`, version `0.3.0`) for **One UI 8.5 (Android 16)**, tested on the **Samsung Galaxy Tab S9**. It replaces or smooths system and launcher transitions with iOS-style physical springs at 120 Hz.

## LSPosed scope

Defined in `app/src/main/res/values/arrays.xml`:
- `com.android.systemui`
- `com.sec.android.app.launcher`

---

## Features and animation bases

### SystemUI (`com.android.systemui`)
- **Unlock into an app ([AppUnlock.java](app/src/main/java/dev/flexy/fluidmotion/AppUnlock.java))**
  - Hooks `KeyguardSecLegacyUnlockAnimationControllerImpl` (`playAppUnlockAnimation`, `updateLeashAlpha`) and `ValueAnimator.setDuration`.
  - Surface zoom (`SurfaceControl`) with a sub-stepped spring and smooth quadratic opacity interpolation.
- **Screen on, screen off and bouncer ([ScreenWakeLock.java](app/src/main/java/dev/flexy/fluidmotion/ScreenWakeLock.java))**
  - **iOS-style wake**: staggered animations of lock screen elements (`KeyguardTouchAnimator`, `ScreenOnAffordanceViewController`, `ScreenOnAffordanceViewController$1$1#emit`), with a fallback through `SecLifecycle.setLifecycle` (`ScreenLifecycle` state `2`) for more consistent behavior with AOD.
  - **Lock / screen off**: `UnlockedScreenOffAnimationController` (`startAnimation`, `animateInKeyguard`, `onStartedWakingUp`) and `KeyguardViewMediator.onStartedGoingToSleep`.
  - **PIN/pattern bouncer**: spring entrance in `KeyguardSecSecurityContainerController.startAppearAnimation`.
  - Every callback that may run on a Binder thread is dispatched to the main thread (`SpringSolver.runOnMain`).
- **Quick panel and notifications ([ShadeFlyIn.java](app/src/main/java/dev/flexy/fluidmotion/ShadeFlyIn.java))**
  - Hooks `SecPanelSplitHelper` (`onPanelExpansionChanged`, `updateState`, `updateTransitionVisibility`), `SecPanelWindowBlurBinder` and `AndroidComposeView.dispatchDraw`.
  - Works with One UI 8.5 Compose (`getChildren$ui_release`, falling back to `getChildren$ui`), animates pieces through `RenderNode`, supports the tablet side transition and resolves `notification_stack_scroller` inside `shadeRootView`.
- **Extra SystemUI effects ([SystemUiEffects.java](app/src/main/java/dev/flexy/fluidmotion/SystemUiEffects.java))**
  - **Volume panel**: spring side entrance in `VolumePanelWindow.onStart` and `SubFullLayoutVolumePanelWindow.onStart`, plus tuning in `VolumePanelMotion.getSeekBarTouchUpAnimation`.
  - **Notifications and heads-up**: entrance and gesture expansion in `ExpandableNotificationRow` (`performAddAnimation`, `onExpandedByGesture`).
  - **Predictive back gesture**: spring parameter tuning in `BackPanelController.updateActiveIndicatorSpringParams`.
  - **Classic QS tiles**: small touch bounce in `QSTileViewImpl.onTouchEvent`.

### One UI Home / Launcher (`com.sec.android.app.launcher`)
- **Fly-in on unlock ([UnlockFlyIn.java](app/src/main/java/dev/flexy/fluidmotion/UnlockFlyIn.java))**
  - Hooks `ILauncherUnlockAnimationController$Stub` to animate icons in `CellLayout`, the search bar, the page indicator and the taskbar.
- **Launcher animations ([LauncherAnimations.java](app/src/main/java/dev/flexy/fluidmotion/LauncherAnimations.java))**
  - **Icons (`IconViewImpl.dispatchTouchEvent`)**: shrink on press (`0.89x`) and bounce on release, keeping velocity continuous.
  - **Folders (`OpenPopupFolderContainer`, `OpenFullFolderContainer`)**: container scale and staggered entrance of the icons inside.
  - **App drawer (`ApplistContainer`)**: smooth entrance when attached, and page snap speed tuning in `FastRecyclerView.getPageSnapDuration`.
  - **Recents (`TaskListContainerView`, `TaskView`)**: staggered card entrance.
  - **Taskbar (`TaskbarView`)**: stiffness and damping tuning in `getCustomStiffness` and `getSpringForce`.
  - **App open and close (`RectFSpringAnim`)**: tuning of `stiffnessX`, `stiffnessY`, `rectStiffness`, `dampingX`, `dampingY` and `rectDamping`.

---

## Technical architecture

- **[Entry.java](app/src/main/java/dev/flexy/fluidmotion/Entry.java)**: entry point declared in `app/src/main/assets/xposed_init`.
- **[SpringSolver.java](app/src/main/java/dev/flexy/fluidmotion/SpringSolver.java)**: spring solver with 4 sub-steps per frame (`SUBSTEPS = 4`), velocity kept across a view's active channels, `Looper.getMainLooper()` handling and temporary, reference-counted use of `View.LAYER_TYPE_HARDWARE`.
- **[SafeHook.java](app/src/main/java/dev/flexy/fluidmotion/SafeHook.java)** / **[Refl.java](app/src/main/java/dev/flexy/fluidmotion/Refl.java)** / **[XLog.java](app/src/main/java/dev/flexy/fluidmotion/XLog.java)**: helpers for hooks guarded with `try/catch Throwable`, safe reflection and logging under the `FluidMotion` tag.
- **[Settings.java](app/src/main/java/dev/flexy/fluidmotion/Settings.java)**, **[SettingsProvider.java](app/src/main/java/dev/flexy/fluidmotion/SettingsProvider.java)**, **[RemoteSettings.java](app/src/main/java/dev/flexy/fluidmotion/RemoteSettings.java)** and **[SettingsActivity.java](app/src/main/java/dev/flexy/fluidmotion/SettingsActivity.java)**: settings shared through a `ContentProvider` (`content://dev.flexy.fluidmotion.settings`), with a separate switch for each animation base.

---

## Build and install

Needs Android SDK `36` (`buildToolsVersion '36.0.0'`, `minSdk 35`, `targetSdk 36`) and JDK 17, with the included Gradle `8.13` wrapper:

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleDebug --no-daemon
```

The APK is written to `app/build/outputs/apk/debug/app-debug.apk`. To install it on the device with ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

After installing an update of the Xposed code, do a **soft reboot** or restart the device so LSPosed reloads the hooks inside `com.android.systemui` and `com.sec.android.app.launcher`.
