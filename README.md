# Fluid Motion (One UI 8.5 / Tab S9)

Módulo LSPosed/Xposed (`dev.flexy.fluidmotion`, versión `0.3.0`) orientado a **One UI 8.5 (Android 16)** y probado en **Samsung Galaxy Tab S9**, que reemplaza o suaviza las transiciones del sistema y del launcher con resortes físicos estilo iOS a 120 Hz.

## Alcance (LSPosed Scope)

Definido en `app/src/main/res/values/arrays.xml`:
- `com.android.systemui`
- `com.sec.android.app.launcher`

---

## Características y bases de animación

### SystemUI (`com.android.systemui`)
- **Desbloqueo hacia app ([AppUnlock.java](app/src/main/java/dev/flexy/fluidmotion/AppUnlock.java))**
  - Hook en `KeyguardSecLegacyUnlockAnimationControllerImpl` (`playAppUnlockAnimation`, `updateLeashAlpha`) y `ValueAnimator.setDuration`.
  - Zoom de superficie (`SurfaceControl`) con resorte sub-paso e interpolación cuadrática suave de opacidad.
- **Encendido, Apagado y Bouncer ([ScreenWakeLock.java](app/src/main/java/dev/flexy/fluidmotion/ScreenWakeLock.java))**
  - **Wake iOS**: animaciones escalonadas de elementos de pantalla de bloqueo (`KeyguardTouchAnimator`, `ScreenOnAffordanceViewController`, `ScreenOnAffordanceViewController$1$1#emit`) con fallback por `SecLifecycle.setLifecycle` (`ScreenLifecycle` estado `2`) para mayor consistencia con AOD.
  - **Lock / Screen Off**: `UnlockedScreenOffAnimationController` (`startAnimation`, `animateInKeyguard`, `onStartedWakingUp`) y `KeyguardViewMediator.onStartedGoingToSleep`.
  - **Bouncer PIN/Patrón**: entrada con resorte en `KeyguardSecSecurityContainerController.startAppearAnimation`.
  - Todos los callbacks potencialmente ejecutados desde hilos Binder se despachan al hilo principal (`SpringSolver.runOnMain`).
- **Panel rápido y notificaciones ([ShadeFlyIn.java](app/src/main/java/dev/flexy/fluidmotion/ShadeFlyIn.java))**
  - Hooks en `SecPanelSplitHelper` (`onPanelExpansionChanged`, `updateState`, `updateTransitionVisibility`), `SecPanelWindowBlurBinder` y `AndroidComposeView.dispatchDraw`.
  - Compatibilidad One UI 8.5 Compose (`getChildren$ui_release` con fallback `getChildren$ui`), piezas mediante `RenderNode`, soporte para transición lateral en tablet y resolución de `notification_stack_scroller` dentro de `shadeRootView`.
- **Efectos extra de SystemUI ([SystemUiEffects.java](app/src/main/java/dev/flexy/fluidmotion/SystemUiEffects.java))**
  - **Panel de volumen**: entrada lateral con resorte en `VolumePanelWindow.onStart` y `SubFullLayoutVolumePanelWindow.onStart`, además de ajuste en `VolumePanelMotion.getSeekBarTouchUpAnimation`.
  - **Notificaciones y Heads-Up**: entrada y expansión por gesto en `ExpandableNotificationRow` (`performAddAnimation`, `onExpandedByGesture`).
  - **Gesto Atrás predictivo**: ajuste de parámetros de resorte en `BackPanelController.updateActiveIndicatorSpringParams`.
  - **QS Tiles clásicos**: micro-rebote táctil en `QSTileViewImpl.onTouchEvent`.

### One UI Home / Launcher (`com.sec.android.app.launcher`)
- **Fly-in al desbloquear ([UnlockFlyIn.java](app/src/main/java/dev/flexy/fluidmotion/UnlockFlyIn.java))**
  - Hook en `ILauncherUnlockAnimationController$Stub` para animar iconos en `CellLayout`, barra de búsqueda, indicador de páginas y taskbar.
- **Animaciones del Launcher ([LauncherAnimations.java](app/src/main/java/dev/flexy/fluidmotion/LauncherAnimations.java))**
  - **Iconos (`IconViewImpl.dispatchTouchEvent`)**: compresión al presionar (`0.89x`) y rebote al soltar con continuidad de velocidad.
  - **Carpetas (`OpenPopupFolderContainer`, `OpenFullFolderContainer`)**: escala del contenedor y entrada escalonada de iconos internos.
  - **Cajón de apps (`ApplistContainer`)**: entrada suave al adjuntarse y ajuste de velocidad de cambio de página en `FastRecyclerView.getPageSnapDuration`.
  - **Recientes (`TaskListContainerView`, `TaskView`)**: entrada escalonada de tarjetas.
  - **Taskbar (`TaskbarView`)**: ajuste de rigidez y amortiguación en `getCustomStiffness` y `getSpringForce`.
  - **Apertura y cierre de apps (`RectFSpringAnim`)**: ajuste de `stiffnessX`, `stiffnessY`, `rectStiffness`, `dampingX`, `dampingY` y `rectDamping`.

---

## Arquitectura técnica

- **[Entry.java](app/src/main/java/dev/flexy/fluidmotion/Entry.java)**: punto de entrada declarado en `app/src/main/assets/xposed_init`.
- **[SpringSolver.java](app/src/main/java/dev/flexy/fluidmotion/SpringSolver.java)**: solucionador de resorte con 4 sub-pasos por frame (`SUBSTEPS = 4`), conservación de velocidad entre canales activos por vista, gestión de `Looper.getMainLooper()` y uso temporal de `View.LAYER_TYPE_HARDWARE` con conteo de referencias.
- **[SafeHook.java](app/src/main/java/dev/flexy/fluidmotion/SafeHook.java)** / **[Refl.java](app/src/main/java/dev/flexy/fluidmotion/Refl.java)** / **[XLog.java](app/src/main/java/dev/flexy/fluidmotion/XLog.java)**: utilidades de hooks protegidos con `try/catch Throwable`, reflexión segura y registro bajo tag `FluidMotion`.
- **[Settings.java](app/src/main/java/dev/flexy/fluidmotion/Settings.java)**, **[SettingsProvider.java](app/src/main/java/dev/flexy/fluidmotion/SettingsProvider.java)**, **[RemoteSettings.java](app/src/main/java/dev/flexy/fluidmotion/RemoteSettings.java)** y **[SettingsActivity.java](app/src/main/java/dev/flexy/fluidmotion/SettingsActivity.java)**: configuración compartida vía `ContentProvider` (`content://dev.flexy.fluidmotion.settings`) con interruptor individual para cada base de animación.

---

## Compilación e instalación

Requiere Android SDK `36` (`buildToolsVersion '36.0.0'`, `minSdk 35`, `targetSdk 36`) y JDK 17 (usando el wrapper Gradle `8.13` incluido):

```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17 ./gradlew assembleDebug --no-daemon
```

El APK generado se ubica en `app/build/outputs/apk/debug/app-debug.apk`. Para instalar en el dispositivo vía ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Después de instalar una actualización de código Xposed, realiza un **reinicio suave (soft-reboot)** o reinicia el dispositivo para que LSPosed recargue los hooks dentro de `com.android.systemui` y `com.sec.android.app.launcher`.
