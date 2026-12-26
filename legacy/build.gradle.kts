val buildLegacy = tasks.register<Exec>("buildLegacy") {
    workingDir(rootDir)
    commandLine("pwsh", "-NoProfile", "-File", "legacy/build.ps1", "-UnsignedRelease")
}

tasks.register<Exec>("assembleRelease") {
    dependsOn(buildLegacy)
    val sdk = requireNotNull(System.getenv("ANDROID_HOME"))
    val tools = file("$sdk/build-tools/36.0.0")
    val apk = rootProject.file("app/build/outputs/apk/release/app-release.apk")
    val signer = if (System.getProperty("os.name").startsWith("Windows")) "apksigner.bat" else "apksigner"
    doFirst { apk.parentFile.mkdirs() }
    commandLine(tools.resolve(signer), "sign", "--ks", rootProject.file("release.keystore"),
        "--ks-key-alias", System.getenv("RELEASE_KEY_ALIAS").orEmpty(),
        "--ks-pass", "env:RELEASE_STORE_PASSWORD", "--key-pass", "env:RELEASE_KEY_PASSWORD",
        "--min-sdk-version", "10", "--v1-signing-enabled", "true", "--v4-signing-enabled", "false",
        "--out", apk, file(".cache/out/legacy-unsigned.apk"))
}
