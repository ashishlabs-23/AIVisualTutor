# Integration review: preserve the floating tutor

Candidate: `integration/universal-foundations`. Merge commit `1eb7377` combines `main` at `9770230` and the only other remote branch, `feature/frontend-dev` at `f688b2f`. The original branches remain intact. The subsequent Stage 00, A1 and B2 changes are separate commits. Merge the candidate as a **merge commit**, not squash, to preserve the frontend ancestry. Recheck branch tips before merging.

## How the conflicts were resolved

| File under `composeApp/src/main/kotlin/` | Decision |
|---|---|
| `context/DynamicTargetPositioningService.kt` | Keep main's abstention when localization fails. A hardcoded Mode rectangle is not proof. The frontend's step-level fallback coordinates remain in the planner. |
| `overlay/OverlayWindow.kt` | Keep the avatar tether, client-origin translation and fallback arrow. Never offset a region already expressed in screen coordinates a second time. |
| `tutor/TutorController.kt` | Retain the existing adapter injection and dynamic target refresh alongside the frontend conversation coordinator and goal/step notifications. |
| `ui/Arrow.kt` | Keep positive-Z directions and badge. Otherwise use the frontend header-aware pointer or normal horizontal arrow. |

`Main.kt` still creates `AvatarWindow`, enables visibility by default and exposes the hide/show control. Both avatar subtrees (eight source and eight test files) match the frontend commit byte-for-byte. Check again from the candidate with:

```sh
git merge-base --is-ancestor f688b2f HEAD
git merge-base --is-ancestor 9770230 HEAD
git diff --exit-code f688b2f HEAD -- composeApp/src/main/kotlin/ui/avatar composeApp/src/test/kotlin/ui/avatar
```

## Windows checks before merging to main

Use a disposable Windows test session. Save work and close personal Blender windows first: some existing live tests forcibly terminate Blender processes.

- [ ] Run `.\gradlew.bat test` on Windows with JDK 17. Record skips and investigate any differences from [baseline](baseline.md).
- [ ] Run `.\gradlew.bat :composeApp:run`. Verify avatar startup, hide, reopen, repositioning, offline state and conversation updates on step changes.
- [ ] In Blender, exercise header and +Z targets with the companion visible and dismissed. Verify tether versus fallback arrow, no duplicate labels and no interception of mouse clicks.
- [ ] Move between scaled monitors and a maximized/restored window. Verify both screen and client coordinates; missing targets must not show a falsely verified pointer.
- [ ] Recheck incoming changes on both source branches. Keep this candidate in draft until a reviewer records live evidence. Do not delete the frontend branch as part of this review.
