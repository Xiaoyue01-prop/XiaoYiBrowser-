# V4 static inventory

Regex candidates include imports, declarations, and comments; review call sites manually. External dependencies and runtime frequencies are not counted.

## spring constructor: 2 matching lines, 1 files

- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 189, 217

## timeline constructor: 33 matching lines, 16 files

- `app/src/main/java/com/example/webedge/AddressEditText.kt`: 131, 176
- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 54
- `app/src/main/java/com/example/webedge/BiometricBrowserActivity.kt`: 378, 532
- `app/src/main/java/com/example/webedge/BiometricGlyph.kt`: 178, 180
- `app/src/main/java/com/example/webedge/CompactBanner.kt`: 55
- `app/src/main/java/com/example/webedge/ElasticPull.kt`: 105, 129
- `app/src/main/java/com/example/webedge/ElasticScrollView.kt`: 81, 101
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 199
- `app/src/main/java/com/example/webedge/LinguaSenseSheetController.kt`: 344, 417, 428
- `app/src/main/java/com/example/webedge/LiquidMotionEngine.kt`: 472
- `app/src/main/java/com/example/webedge/OrbGlyph.kt`: 147
- `app/src/main/java/com/example/webedge/PullToRefresh.kt`: 185
- `app/src/main/java/com/example/webedge/ReaderReachFusion.kt`: 101
- `app/src/main/java/com/example/webedge/SelectionPillController.kt`: 122, 242, 252, 343, 346, 954, 995, 1002, 1028
- `app/src/main/java/com/example/webedge/SheetChoiceNavigation.kt`: 140
- `app/src/main/java/com/example/webedge/ToolbarController.kt`: 194, 644, 681

## native view animator: 10 matching lines, 4 files

- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 244
- `app/src/main/java/com/example/webedge/BiometricBrowserActivity.kt`: 326, 383
- `app/src/main/java/com/example/webedge/LinguaSenseSheetController.kt`: 343, 346, 353, 420, 481
- `app/src/main/java/com/example/webedge/TabDestinationPreview.kt`: 105, 129

## frame scheduling: 29 matching lines, 12 files

- `app/src/main/java/com/example/webedge/BiometricBrowserActivity.kt`: 395, 401
- `app/src/main/java/com/example/webedge/EntryListSheet.kt`: 680, 681
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 30, 851, 861, 870
- `app/src/main/java/com/example/webedge/MenuController.kt`: 483, 484, 485
- `app/src/main/java/com/example/webedge/OrbMenuController.kt`: 367, 368, 369
- `app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt`: 676, 677
- `app/src/main/java/com/example/webedge/ReaderModeController.kt`: 13, 373, 379
- `app/src/main/java/com/example/webedge/ScreenTranslateController.kt`: 314
- `app/src/main/java/com/example/webedge/SelectionPillController.kt`: 948, 1036, 1045
- `app/src/main/java/com/example/webedge/TabDestinationPreview.kt`: 103
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt`: 1211, 1212, 1411, 1412
- `app/src/main/java/com/example/webedge/VisualImageCapture.kt`: 127

## pre-draw / frame commit: 50 matching lines, 22 files

- `app/src/main/java/com/example/webedge/AdaptiveViewportController.kt`: 96
- `app/src/main/java/com/example/webedge/AddressGlassView.kt`: 27, 46
- `app/src/main/java/com/example/webedge/AnchoredChoiceMenu.kt`: 180, 194
- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 442
- `app/src/main/java/com/example/webedge/BiometricBrowserActivity.kt`: 398, 412
- `app/src/main/java/com/example/webedge/BrowserBottomSheet.kt`: 362, 446
- `app/src/main/java/com/example/webedge/CompactBanner.kt`: 73, 74
- `app/src/main/java/com/example/webedge/EntryListSheet.kt`: 677
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 1533, 1705
- `app/src/main/java/com/example/webedge/LiquidMotionEngine.kt`: 79, 453
- `app/src/main/java/com/example/webedge/MenuController.kt`: 476
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 103, 132, 340, 343
- `app/src/main/java/com/example/webedge/OrbMenuController.kt`: 71, 362, 433, 438
- `app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt`: 354, 500, 672
- `app/src/main/java/com/example/webedge/ReaderModeController.kt`: 376, 985
- `app/src/main/java/com/example/webedge/RotationDiagnostics.kt`: 16, 116, 126, 135
- `app/src/main/java/com/example/webedge/ScreenTranslateController.kt`: 80, 148, 153, 312
- `app/src/main/java/com/example/webedge/TabBackdrop.kt`: 97
- `app/src/main/java/com/example/webedge/TabDestinationPreview.kt`: 98
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt`: 1207, 1408, 1850, 1859
- `app/src/main/java/com/example/webedge/ToolbarController.kt`: 123, 155, 202, 208
- `app/src/main/java/com/example/webedge/VisualImageCapture.kt`: 125

## affine / pull: 20 matching lines, 8 files

- `app/src/main/java/com/example/webedge/AddressGlassView.kt`: 62, 63, 70
- `app/src/main/java/com/example/webedge/AnchoredChoiceMenu.kt`: 59
- `app/src/main/java/com/example/webedge/ElasticPull.kt`: 156, 157, 165, 166
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 1713
- `app/src/main/java/com/example/webedge/LiveAffineCoordinates.kt`: 8, 18, 25, 30
- `app/src/main/java/com/example/webedge/MenuCardLayout.kt`: 17, 18, 19
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 180, 198, 206
- `app/src/main/java/com/example/webedge/PillBackdropSampler.kt`: 82

## surface selection: 47 matching lines, 14 files

- `app/src/main/java/com/example/webedge/AddressGlassView.kt`: 11
- `app/src/main/java/com/example/webedge/ContextMenuController.kt`: 355, 357, 358, 481
- `app/src/main/java/com/example/webedge/GlassSearchPill.kt`: 62, 79
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 815, 822, 922, 934, 966, 978, 998, 999, 1000, 1010, 1016, 1019, 1022, 1025, 1031, 1032, 1034, 1046, 1536
- `app/src/main/java/com/example/webedge/LiveAffineCoordinates.kt`: 15
- `app/src/main/java/com/example/webedge/LocalGlassLens.kt`: 24, 79
- `app/src/main/java/com/example/webedge/MainActivity.kt`: 802
- `app/src/main/java/com/example/webedge/MenuCardLayout.kt`: 15
- `app/src/main/java/com/example/webedge/MenuController.kt`: 403, 406, 1547, 1602, 1770, 1830
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 50
- `app/src/main/java/com/example/webedge/OrbMenuController.kt`: 76
- `app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt`: 325, 569, 573
- `app/src/main/java/com/example/webedge/SelectionPillController.kt`: 60, 712
- `app/src/main/java/com/example/webedge/ToolbarController.kt`: 495, 1028, 1031

## optics / effect: 53 matching lines, 5 files

- `app/src/main/java/com/example/webedge/GlassMorphRenderer.kt`: 75, 77, 82, 83, 85, 86, 87, 88, 89, 90, 91, 100
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 737, 738, 739, 740, 741, 742, 743, 744
- `app/src/main/java/com/example/webedge/LiquidGlassBlurView.kt`: 90, 92, 94, 96, 98, 99, 100, 101, 102, 115, 153, 171, 172, 173, 174, 175, 177, 178, 181, 182, 184, 200
- `app/src/main/java/com/example/webedge/LocalGlassLens.kt`: 37, 38, 39, 40, 41, 42, 50, 51, 52, 53
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 405

## blur hold / frame-rate: 29 matching lines, 11 files

- `app/src/main/java/com/example/webedge/AddressEditText.kt`: 93, 100
- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 76, 77, 80, 81, 228, 232
- `app/src/main/java/com/example/webedge/EntryListSheet.kt`: 78, 171
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 848, 896, 897
- `app/src/main/java/com/example/webedge/LiquidMotionEngine.kt`: 451, 468, 616, 649
- `app/src/main/java/com/example/webedge/MainActivity.kt`: 1067
- `app/src/main/java/com/example/webedge/MenuController.kt`: 816
- `app/src/main/java/com/example/webedge/OrbMenuController.kt`: 59, 304
- `app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt`: 86, 164
- `app/src/main/java/com/example/webedge/ReaderModeController.kt`: 797, 803, 952, 1004
- `app/src/main/java/com/example/webedge/ReaderReachFusion.kt`: 90, 114

## delayed callback: 174 matching lines, 36 files

- `app/src/main/java/com/example/webedge/AdaptiveViewportController.kt`: 65, 109, 114, 121
- `app/src/main/java/com/example/webedge/AddressEditText.kt`: 114, 165, 187, 199, 242
- `app/src/main/java/com/example/webedge/AnimationSystem.kt`: 121
- `app/src/main/java/com/example/webedge/BiometricBrowserActivity.kt`: 212, 223, 324, 376, 408, 448, 539, 605
- `app/src/main/java/com/example/webedge/BrowserFullscreenController.kt`: 73, 77, 78, 116, 120, 218
- `app/src/main/java/com/example/webedge/BrowserSheetMotion.kt`: 207
- `app/src/main/java/com/example/webedge/BrowserToolsController.kt`: 135, 142, 426, 432
- `app/src/main/java/com/example/webedge/EntryListSheet.kt`: 540, 541, 686
- `app/src/main/java/com/example/webedge/GlassDialogController.kt`: 457
- `app/src/main/java/com/example/webedge/GlassSystem.kt`: 1489, 1494, 1759, 1760, 1764, 1765, 1817, 1832, 1833, 1874, 1875, 1893, 1894
- `app/src/main/java/com/example/webedge/LiquidMotionEngine.kt`: 418, 536
- `app/src/main/java/com/example/webedge/ListeningSpaceSheet.kt`: 93
- `app/src/main/java/com/example/webedge/MainActivity.kt`: 208, 210, 353, 358, 2694, 2701, 2709
- `app/src/main/java/com/example/webedge/MenuController.kt`: 233, 275, 492, 912, 944, 948, 2027, 2122
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 317, 322, 323, 352, 365
- `app/src/main/java/com/example/webedge/OrbMenuController.kt`: 376
- `app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt`: 440, 682, 761
- `app/src/main/java/com/example/webedge/PageTransitionController.kt`: 285, 286, 298
- `app/src/main/java/com/example/webedge/PictureInPictureController.kt`: 124, 125
- `app/src/main/java/com/example/webedge/PillBackdropSampler.kt`: 67, 155
- `app/src/main/java/com/example/webedge/PopupWindowController.kt`: 404, 412
- `app/src/main/java/com/example/webedge/PullToRefresh.kt`: 191, 192, 198, 220
- `app/src/main/java/com/example/webedge/ReaderModeController.kt`: 127, 175, 319, 384, 507, 993, 1475, 1515
- `app/src/main/java/com/example/webedge/ReaderSpeechService.kt`: 167, 169, 175, 213, 289, 290, 301, 349, 380, 401, 419, 420, 437, 464, 480, 493, 497, 499, 510, 514, 515, 522, 636
- `app/src/main/java/com/example/webedge/ReaderSuggestionController.kt`: 94, 170, 176
- `app/src/main/java/com/example/webedge/SelectionPillController.kt`: 108, 127, 445, 446, 464, 504, 525, 546, 990, 1043, 1050
- `app/src/main/java/com/example/webedge/SelectionSmoothViewport.kt`: 43
- `app/src/main/java/com/example/webedge/SmartGripController.kt`: 100, 101, 105, 106, 125, 277, 291, 292, 375, 376, 420, 432, 433, 443
- `app/src/main/java/com/example/webedge/SmartOrganizerController.kt`: 78, 228, 230
- `app/src/main/java/com/example/webedge/Store.kt`: 172, 184, 424, 425, 448
- `app/src/main/java/com/example/webedge/TabDestinationPreview.kt`: 74, 92, 121, 122
- `app/src/main/java/com/example/webedge/TabPersistenceController.kt`: 31, 32, 43, 54
- `app/src/main/java/com/example/webedge/TabSwipeController.kt`: 443, 444, 480
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt`: 671, 857, 1217, 1359, 1417, 1507, 1842
- `app/src/main/java/com/example/webedge/ToastController.kt`: 114
- `app/src/main/java/com/example/webedge/ToolbarController.kt`: 350

## capture / bitmap: 33 matching lines, 11 files

- `app/src/main/java/com/example/webedge/BrowserBottomSheet.kt`: 361
- `app/src/main/java/com/example/webedge/DownloadLiveUpdate.kt`: 554
- `app/src/main/java/com/example/webedge/FootballVisuals.kt`: 160, 172
- `app/src/main/java/com/example/webedge/MenuController.kt`: 1114, 1132
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt`: 96, 332, 378, 396
- `app/src/main/java/com/example/webedge/PageTransitionController.kt`: 91
- `app/src/main/java/com/example/webedge/PillBackdropSampler.kt`: 10, 30, 119, 120, 128, 135
- `app/src/main/java/com/example/webedge/ScreenTranslateController.kt`: 16, 322, 325, 326
- `app/src/main/java/com/example/webedge/TabBackdrop.kt`: 10, 58
- `app/src/main/java/com/example/webedge/TabManager.kt`: 383, 390, 393, 400
- `app/src/main/java/com/example/webedge/VisualImageCapture.kt`: 10, 134, 139, 144, 148, 149
