# A3: Projection and overlay isolation

The shared positioning service delegates to `TargetProjectionStrategy` before UI Automation, OCR and visual grounding. The default strategy does nothing. `BlenderModule` supplies scene-object selection, viewport projection, visibility confidence and movement hints. An authoritative miss suppresses stale highlights in the controller, avatar, panel and overlay; a strategy that declines the target allows ordinary localization.

`OverlayTarget` supplies window identity, visibility and client origin. `BlenderOverlayTarget` owns native lookup and focus activation. For bound sessions it rejects a different process or window handle. The renderer withholds guidance for unavailable, minimized and background targets. Client coordinates are translated once, then adjusted for the virtual desktop origin. Without a locator only explicit screen coordinates are eligible.

## Validation

Headless Linux ARM64, Java 17 and Gradle 8.9. Comparison: `570db8b`.

| Scope | Passed | Failed | Skipped |
|---|---:|---:|---:|
| Focused run | 396 | 0 | 4 |
| Avatar, included above | 84 | 0 | 0 |
| New projection and overlay tests, included above | 15 | 0 | 0 |
| Full run | 910 | 10 | 23 |
| Previous full run | 895 | 10 | 23 |

The full build remains red with the same six native Tesseract failures, two headless phase runners, one headless screen-bounds test and one Windows Blender capture test. The focused build passed.

```sh
unset DISPLAY
bash gradlew :composeApp:test --max-workers=3 --tests 'adapter.*' --tests 'ui.avatar.*' --tests 'context.*Projection*' --tests 'context.DynamicTargetPositioningServiceTest' --tests 'overlay.OverlayTargetTest' --tests 'overlay.Live3DObjectHighlightingPipelineTest' --tests 'overlay.Phase14DesktopOverlayTest' --tests 'tutor.*'
bash gradlew test --max-workers=3
```

`AvatarView.kt` and the original avatar test directory match frontend commit `f688b2f`. A launch under Xvfb with Openbox and a compositor showed both the 400 × 610 tutor panel and 440 × 260 avatar window. This was not a live Windows Blender session. Windows focus transitions, native click-through and multi-monitor DPI behavior still require on-device validation. Recovery isolation remains separate from the projection and overlay work.
