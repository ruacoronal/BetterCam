# Contributing

Bug reports, translations, looks and code are all welcome.

## Building

You need JDK 21 and the Android SDK (platform 37.1). Then:

```
./gradlew :app:assembleDebug
```

## Before you open a pull request

```
./gradlew :imaging:test :app:testDebugUnitTest :app:lintDebug
```

- Put image maths into `:imaging` with a test. It is plain Kotlin and needs no device.
- Offer a control only if the bound camera supports it: add the check to `CameraCaps`.
- Anything that changes colour goes through the LUT, so that preview, photo and video stay identical.
- New text goes into every `strings.xml`. Leave a language out if you do not speak it; English is the fallback.

## Adding a look

Looks live in `imaging/src/main/kotlin/com/bettercam/imaging/Looks.kt`. A look is a `ColorRecipe`, so it is a few numbers and not a file. Please do not name looks after film brands or use LUTs you have no right to share.

## Adding a language

Copy `app/src/main/res/values/strings.xml` to `values-<code>/` and translate it. Android's language picker finds it by itself.
