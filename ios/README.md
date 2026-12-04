# Live Interpreter — iOS (Phase 6)

## Contents
- `../shared/arbiter_test_vectors.json`: Frozen cross-platform test vectors (Android & iOS must both pass).
- `InterpreterCore/`: Cross-platform Swift Package (`HandsFreeArbiter`, `TokenClient`, `TranslationModels`) verified with `swift test`.
- `LiveInterpreterApp/`: SwiftUI app + `AudioRouteEngine.swift` (Phase 6 `overrideOutputAudioPort(.speaker)` vs Bluetooth A2DP prototype).

## Opening & Running on iPhone 13 (once Xcode is installed)
1. Install **Xcode** from the Mac App Store.
2. Create a new iOS App target in Xcode (`LiveInterpreter`, SwiftUI, iOS 16+) and drag `LiveInterpreterApp/*.swift` into the target.
3. Add local Swift Package `ios/InterpreterCore` and remote SPM package `https://github.com/Azure-Samples/cognitive-services-speech-sdk-ios` (or CocoaPods `MicrosoftCognitiveServicesSpeech-iOS`).
4. In **Signing & Capabilities**, enable **Background Modes → Audio, AirPlay, and Picture in Picture**, and add `NSMicrophoneUsageDescription` in `Info.plist`.
5. Plug in your **iPhone 13** via USB, select it as the run destination, and test `AudioRouteEngine.playGerman(...)` with Bluetooth earphones connected first.
