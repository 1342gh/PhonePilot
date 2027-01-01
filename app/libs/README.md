# libxposed API compile-only jar

`libxposed-api-102.0.0.jar` is the `classes.jar` extracted from the official
`api-102.0.0.aar` release asset:

https://github.com/libxposed/api/releases/tag/102.0.0

It is used only as a `compileOnly` dependency for `AiConsoleModule`. The Xposed API is provided at
runtime by LSPosed and must not be bundled into the APK. The local jar is used because Maven
Central returned HTTP 403 from this build environment.
