/*
 * Copyright 2024 The Chromium Authors. All rights reserved.
 * Use of this source code is governed by a BSD-style license that can be
 * found in the LICENSE file.
 */

import okhttp3.internal.immutableListOf
import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.models.ProductRelease
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Internal
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

// Specify UTF-8 for all compilations so we avoid Windows-1252.
allprojects {
  tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
  }
  tasks.withType<Test> {
    systemProperty("file.encoding", "UTF-8")
  }
}

repositories {
  mavenCentral()
  maven("https://cache-redirector.jetbrains.com/packages.jetbrains.team/maven/p/ij/intellij-ide-starter")
  maven("https://mvnrepository.com/artifact/com.jetbrains.intellij.tools/ide-starter-driver")
  intellijPlatform {
    defaultRepositories()
  }
}

plugins {
  // https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin.html
  // https://plugins.gradle.org/plugin/org.jetbrains.intellij.platform
  // https://plugins.gradle.org/plugin/org.jetbrains.kotlin.jvm
  id("java") // Java support
  alias(libs.plugins.intellij.platform) // IntelliJ Platform Gradle Plugin
  alias(libs.plugins.kotlin.jvm) // Kotlin support
  alias(libs.plugins.changelog) // Gradle Changelog Plugin
  alias(libs.plugins.kover)
  idea // IntelliJ IDEA support
}

val commitHash by lazy {
  System.getenv("KOKORO_GIT_COMMIT")?.takeIf { it.isNotBlank() }?.take(7) ?: try {
    providers.exec {
      commandLine("git", "rev-parse", "--short", "HEAD")
    }.standardOutput.asText.get().trim().take(7)
  } catch (_: Exception) {
    // Catching all exceptions here is intentional: if git is not installed, or if this is built
    // outside of a git repository clone (e.g. from a source zip release), we want the build
    // to gracefully proceed with an empty hash instead of crashing.
    ""
  }
}

// By default (e.g. when we call `runIde` during development), the plugin version is SNAPSHOT
var flutterPluginVersion = "SNAPSHOT"

val isRelease = providers.gradleProperty("release").isPresent
val isDev = providers.gradleProperty("dev").isPresent
val singleIdeVersionProvider = providers.gradleProperty("singleIdeVersion")

// Otherwise, we will decide on the proper semver-formatted version from the CHANGELOG.
// Note: The CHANGELOG follows the style from https://keepachangelog.com/en/1.0.0/ so that we can use the gradle changelog plugin.
if (isRelease) {
  // If we are building for a release, the changelog should be updated with the latest version.
  flutterPluginVersion = changelog.getLatest().version
} else if (isDev) {
  // If we are building the dev version, the version label will increment the latest version from the changelog and append the date.
  val latestVersion = changelog.getLatest().version
  val majorVersion = latestVersion.substringBefore('.').toInt()
  val nextMajorVersion = majorVersion + 1
  val datestamp = DateTimeFormatter.ofPattern("yyyyMMdd").format(LocalDate.now())
  flutterPluginVersion = "$nextMajorVersion.0.0-dev.$datestamp"

  if (commitHash.isNotEmpty()) {
    flutterPluginVersion += "-$commitHash"
  }
}

val androidStudioVersion = providers.gradleProperty("androidStudioVersion").get()
val dartPluginVersion = providers.gradleProperty("dartPluginVersion").get()
val sinceBuildInput = providers.gradleProperty("sinceBuild").get()
val javaVersion = providers.gradleProperty("javaVersion").get()
group = "io.flutter"

// For debugging purposes:
println("flutterPluginVersion: $flutterPluginVersion")
println("androidStudioVersion: $androidStudioVersion")
println("dartPluginVersion: $dartPluginVersion")
println("sinceBuild: $sinceBuildInput")
println("javaVersion: $javaVersion")
println("group: $group")

var jvmVersion: JvmTarget
jvmVersion = when (javaVersion) {
  "17" -> {
    JvmTarget.JVM_17
  }

  "21" -> {
    JvmTarget.JVM_21
  }

  else -> {
    throw IllegalArgumentException("javaVersion must be defined in the product matrix as either \"17\" or \"21\", but is not for $androidStudioVersion")
  }
}

// The plugin runs on the Kotlin standard library bundled with the IDE, so compile against the
// stdlib API of the oldest supported IDE (sinceBuild). Kotlin 2.5 no longer accepts API 2.1, and
// with API 2.5 it emits calls to kotlin.coroutines.jvm.internal.TailCallAsyncStackTraceEntryKt,
// which 2025.3 lacks (https://github.com/flutter/flutter-intellij/issues/9305).
// Bundled versions: https://plugins.jetbrains.com/docs/intellij/using-kotlin.html
val kotlinApiVersionForSinceBuild = mapOf(
  "253" to KotlinVersion.KOTLIN_2_2, // 2025.3 bundles 2.2.20
  "261" to KotlinVersion.KOTLIN_2_3, // 2026.1 bundles 2.3.x
)
// Key on the branch so a full build number (for example 253.28294) also matches.
val sinceBranch = sinceBuildInput.substringBefore('.')
val kotlinApiVersion = kotlinApiVersionForSinceBuild[sinceBranch]
  ?: error("No Kotlin API version for sinceBuild=$sinceBuildInput (branch $sinceBranch). Add the stdlib version bundled with that IDE to kotlinApiVersionForSinceBuild.")

kotlin {
  compilerOptions {
    apiVersion.set(kotlinApiVersion)
    jvmTarget = jvmVersion
  }
  // This is how you specify the specific JVM requirements, this may be a requirement for the Starter test framework
//  jvmToolchain {
//    languageVersion = JavaLanguageVersion.of(21)
//    @Suppress("UnstableApiUsage")
//    vendor = JvmVendorSpec.JETBRAINS
//  }
}

var javaCompatibilityVersion: JavaVersion
javaCompatibilityVersion = when (javaVersion) {
  "17" -> {
    JavaVersion.VERSION_17
  }

  "21" -> {
    JavaVersion.VERSION_21 // all later versions of java can build against the earlier versions
  }

  else -> {
    throw IllegalArgumentException("javaVersion must be defined in the product matrix as either \"17\" or \"21\", but is not for $androidStudioVersion")
  }
}

// Without auto-provisioning, the running JVM is the toolchain, so it must be able to target javaVersion.
if (JavaVersion.current() < javaCompatibilityVersion) {
  throw GradleException(
    "Gradle is running on JDK ${JavaVersion.current().majorVersion}, but JDK $javaVersion or newer is required. " +
      "Set JAVA_HOME (or the IDE's Gradle JVM) to JDK $javaVersion+."
  )
}

java {
  toolchain {
    // Dynamically use the running JVM version for the toolchain so Gradle does not search for or download a
    // specific JDK on CI or locally. The bytecode level is still enforced by `options.release` and `jvmTarget`.
    languageVersion.set(JavaLanguageVersion.of(JavaVersion.current().majorVersion))
  }
  sourceCompatibility = javaCompatibilityVersion
  targetCompatibility = javaCompatibilityVersion
}

tasks.withType<JavaCompile>().configureEach {
  // Enforce the target bytecode version and standard library API level, since the toolchain may be newer.
  options.release.set(javaVersion.toInt())
}

tasks.withType<KotlinCompile>().configureEach {
  compilerOptions {
    // Same as above, but for Kotlin; otherwise jvmTarget defaults to the (possibly newer) toolchain version.
    jvmTarget.set(jvmVersion)
  }
}

sourceSets {
  main {
    java.srcDirs(listOf("src"))
    kotlin.srcDirs(listOf("src"))
    resources.srcDirs(
      listOf(
        "src",
        "resources"
      )
    )
  }
  test {
    java.srcDirs(
      listOf(
        "testSrc/unit"
      )
    )
    kotlin.srcDirs("testSrc/unit")
    resources.srcDirs(
      listOf(
        "resources",
        "testData",
        "testSrc/unit"
      )
    )
  }

  create("integration", Action<SourceSet> {
    java.srcDirs("testSrc/integration")
    kotlin.srcDirs("testSrc/integration")
    resources.srcDirs("testSrc/integration")
    compileClasspath += sourceSets["main"].output + sourceSets["test"].output
    runtimeClasspath += sourceSets["main"].output + sourceSets["test"].output
  })
}

// Configure IntelliJ IDEA to recognize integration as test sources
idea {
  module {
    testSources.from(sourceSets["integration"].kotlin.srcDirs)
    testResources.from(sourceSets["integration"].resources.srcDirs)
  }
}

val integrationImplementation: Configuration by configurations.getting {
  extendsFrom(configurations.testImplementation.get())
}

val integrationRuntimeOnly: Configuration by configurations.getting {
  extendsFrom(configurations.testRuntimeOnly.get())
}

dependencies {
  intellijPlatform {
    // Documentation on the default target platform methods:
    // https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html#default-target-platforms
    // Android Studio versions can be found at: https://plugins.jetbrains.com/docs/intellij/android-studio-releases-list.html
    try {
      androidStudio(androidStudioVersion)
    } catch (e: Exception) {
      throw GradleException(
        "Failed to resolve Android Studio / IDEA download URL. This is likely due to a network issue blocking the download URL. Please check your internet connection or VPN.",
        e
      )
    }
    testFramework(TestFrameworkType.Platform)
    testFramework(TestFrameworkType.Starter, configurationName = "integrationImplementation")
    testFramework(TestFrameworkType.JUnit5, configurationName = "integrationImplementation")

    // Plugin dependency documentation:
    // https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-dependencies-extension.html#plugins
    // https://plugins.jetbrains.com/docs/intellij/plugin-dependencies.html#project-setup
    bundledPlugins(
      immutableListOf(
        "com.intellij.java",
        "com.intellij.properties",
        "JUnit",
        "Git4Idea",
        "org.jetbrains.kotlin",
        "org.jetbrains.plugins.gradle",
        "org.jetbrains.plugins.yaml",
        "org.jetbrains.android",
        "com.android.tools.idea.smali"
      )
    )
    plugin("Dart:$dartPluginVersion")
    plugin("com.redhat.devtools.lsp4ij:${libs.versions.lsp4ij.get()}")
    bundledModule("intellij.platform.langInjection")

    bundledModule("intellij.platform.coverage")
    bundledModule("intellij.platform.coverage.agent")
    pluginVerifier()
  }

  compileOnly(libs.jetbrains.annotations)
  testImplementation(libs.jetbrains.annotations)
  compileOnly(libs.guava.android)
  compileOnly(libs.gson)
  testImplementation(libs.guava.jre)
  testImplementation(libs.gson)
  testImplementation(libs.junit)
  testImplementation(libs.bytebuddy)
  implementation(
    fileTree(
      mapOf(
        "dir" to "${project.rootDir}/third_party/lib/jxbrowser",
        "include" to listOf("*.jar")
      )
    )
  )

  // UI Test dependencies
  integrationImplementation(libs.kodein.di)
  integrationImplementation(libs.kotlinx.coroutines)

  // JUnit 5 is required for UI tests
  integrationImplementation(libs.junit.jupiter)
  integrationRuntimeOnly(libs.junit.platform.launcher)
}

intellijPlatform {
  pluginConfiguration {
    version = flutterPluginVersion
    ideaVersion {
      sinceBuild = sinceBuildInput
    }
    changeNotes = provider {
      project.changelog.renderItem(project.changelog.getLatest(), Changelog.OutputType.HTML)
    }
  }

  // Verifier documentation
  // https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html#intellijPlatform-pluginVerification
  // https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-extension.html#intellijPlatform-pluginVerification-ides
  pluginVerification {
    // https://github.com/JetBrains/intellij-plugin-verifier/?tab=readme-ov-file#specific-options
    // https://github.com/JetBrains/intellij-plugin-verifier
    cliPath = file("./third_party/lib/verifier-cli-1.398-all.jar")
    failureLevel = listOf(
      // TODO(team) Ideally all of the following FailureLevels should be enabled:
      // https://github.com/flutter/flutter-intellij/issues/8361
      VerifyPluginTask.FailureLevel.COMPATIBILITY_WARNINGS,
      VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
//      VerifyPluginTask.FailureLevel.DEPRECATED_API_USAGES, // https://github.com/flutter/flutter-intellij/issues/7718
//      VerifyPluginTask.FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
      VerifyPluginTask.FailureLevel.EXPERIMENTAL_API_USAGES,
//      VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
//      VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
      VerifyPluginTask.FailureLevel.NON_EXTENDABLE_API_USAGES,
      VerifyPluginTask.FailureLevel.PLUGIN_STRUCTURE_WARNINGS,
      VerifyPluginTask.FailureLevel.MISSING_DEPENDENCIES,
      VerifyPluginTask.FailureLevel.INVALID_PLUGIN,
      VerifyPluginTask.FailureLevel.NOT_DYNAMIC,
    )
    verificationReportsFormats = VerifyPluginTask.VerificationReportsFormats.ALL
    subsystemsToCheck = VerifyPluginTask.Subsystems.ALL
    ides {
      // `singleIdeVersion` is only intended for use by GitHub actions to enable deleting instances of IDEs after testing.
      if (singleIdeVersionProvider.isPresent) {
        val singleIdeVersion = singleIdeVersionProvider.get()
        select {
          types = listOf(IntelliJPlatformType.AndroidStudio)
          channels = listOf(ProductRelease.Channel.RELEASE)
          sinceBuild = singleIdeVersion
          untilBuild = "$singleIdeVersion.*"
        }
      } else {
        recommended()
      }
    }
  }
}

// If we don't delete old versions of the IDE during `verifyPlugin`, then GitHub action bots can run out of space.
tasks.withType<VerifyPluginTask> {
  if (singleIdeVersionProvider.isPresent) {
    doLast {
      ides.forEach { ide ->
        if (ide.exists()) {
          // This isn't a clean deletion because gradle has internal logic for tagging that it has downloaded something, and the tagging
          // isn't deleted. So if we were to run `./gradlew verifyPlugin -PsingleIdeVersion=<someVersion` twice in a row, the second time
          // would fail due to gradle thinking that there should be an IDE at a place it recorded from the last run.
          println("Deleting IDE directory at ${ide.path}")
          val result = ide.deleteRecursively()
          println("IDE was deleted? $result")
        }
      }
    }
  }
}

intellijPlatformTesting.testIde.register("integration") {
  task {
    description = "Runs integration tests"
    group = "verification"
    testClassesDirs = sourceSets["integration"].output.classesDirs
    classpath += sourceSets["integration"].runtimeClasspath
    useJUnitPlatform()

    // UI tests should run sequentially (not in parallel) to avoid conflicts
    maxParallelForks = 1

    // Increase memory for UI tests
    minHeapSize = "1g"
    maxHeapSize = "4g"

    // Resolve the plugin archive lazily via CommandLineArgumentProvider so that the `archiveFileName` override on
    // `buildPlugin` (configured later in this file) applies; `Test.systemProperty(String, Any)` does not unwrap
    // `Provider` values and instead calls `Provider.toString()`.
    val pluginArchive = project.tasks.buildPlugin.flatMap { it.archiveFile }
    jvmArgumentProviders += CommandLineArgumentProvider {
      listOf("-Dpath.to.build.plugin=${pluginArchive.get().asFile.absolutePath}")
    }
    systemProperty("dart.plugin.version", dartPluginVersion.trim())
    systemProperty(
      "allure.results.directory", project.layout.buildDirectory.get().asFile.absolutePath + "/allure-results"
    )

    // Disable IntelliJ test listener that conflicts with standard JUnit
    systemProperty("idea.test.cyclic.buffer.size", "0")

    // Add required JVM arguments
    jvmArgumentProviders += CommandLineArgumentProvider {
      mutableListOf(
        "--add-opens=java.base/java.lang=ALL-UNNAMED",
        "--add-opens=java.desktop/javax.swing=ALL-UNNAMED",
        // The test JVM only drives the IDE remotely; keep AWT headless so JBR does not start Wayland toolkit threads
        // (e.g. WLKeyboard.KeyRepeatManager) that Starter's ThreadLeakTracker reports as leaks.
        "-Djava.awt.headless=true"
      )
    }

    dependsOn(project.tasks.buildPlugin)
  }
}

// Documentation for printProductsReleases:
// https://plugins.jetbrains.com/docs/intellij/tools-intellij-platform-gradle-plugin-faq.html#how-to-check-the-latest-available-eap-release
tasks {
  printProductsReleases {
    channels = listOf(ProductRelease.Channel.RELEASE, ProductRelease.Channel.EAP)
    types = listOf(IntelliJPlatformType.IntellijIdeaCommunity, IntelliJPlatformType.IntellijIdeaUltimate, IntelliJPlatformType.AndroidStudio)
    untilBuild = provider { null }

    doLast {
      productsReleases.get().max()
      println()
      println("Mapping printProductsReleases output to ideV:")
      println(" - The prefix (e.g., IU-, IC-, AI-) maps to -Pide (Ultimate, IntelliJ, Android Studio).")
      println(" - The number part (e.g., 261.23567.71) maps to -PideV.")
      println(" - Example: IU-261.23567.71 -> -Pide=Ultimate -PideV=261.23567.71")
      println(" - Example: AI-2025.3.3.6 -> -Pide=AndroidStudio -PideV=2025.3.3.6")

      println()
    }
  }
  prepareJarSearchableOptions {
    enabled = false
  }
  buildSearchableOptions {
    enabled = false
  }
  test {
    useJUnit()
    testLogging {
      showCauses = true
      showStackTraces = true
      showStandardStreams = true
      exceptionFormat = TestExceptionFormat.FULL
      events("skipped", "failed")
    }
  }
}

intellijPlatformTesting {
  runIde {
    register("runTarget") {
      val target = project.findProperty("ide") as? String
      val version = project.findProperty("ideV") as? String
      
      val actualTarget = target ?: "AndroidStudio"
      type = when (actualTarget) {
        "IntelliJ" -> IntelliJPlatformType.IntellijIdeaCommunity
        "Ultimate" -> IntelliJPlatformType.IntellijIdeaUltimate
        else -> IntelliJPlatformType.AndroidStudio
      }
      this.version = version ?: androidStudioVersion
    }
  }
}

tasks.named("runTarget") {
  val target = project.findProperty("ide") as? String
  val version = project.findProperty("ideV") as? String
  
  doFirst {
    if (target == null && version == null) {
      println("============================================================")
      println("runTarget - Available Options")
      println("============================================================")
      println("Valid values for -Pide:")
      println(" - AndroidStudio (default)")
      println(" - IntelliJ (IntelliJ IDEA Community)")
      println(" - Ultimate (IntelliJ IDEA Ultimate)")
      println()
      println("Valid values for -PideV:")
      println(" - Any valid version string for the selected IDE.")
      println(" - Examples for IntelliJ/Ultimate: 2024.1, 2024.2, 2024.3, 2025.1")
      println(" - Run './gradlew printProductsReleases' to see the full list.")
      println()
      println("Examples:")
      println(" ./gradlew runTarget -Pide=IntelliJ -PideV=2025.1")
      println(" ./gradlew runTarget -Pide=Ultimate -PideV=2025.1")
      println("============================================================")
      println("Stopping execution. Please run with parameters to launch a specific IDE.")
      
      throw org.gradle.api.tasks.StopExecutionException()
    }
  }
}

// A task to print the classpath used for compiling an IntelliJ plugin
// Run with `./gradlew printCompileClasspath --no-configuration-cache `
tasks.register<Task>("printCompileClasspath") {
  doLast {
    println("--- Begin Compile Classpath ---")
    configurations.getByName("compileClasspath").forEach { file ->
      println(file.absolutePath)
    }
    println("--- End Compile Classpath ---")
  }
}

// This finds the JxBrowser license key from the environment and writes it to a file.
// This is only used by the dev build on kokoro for now.
val writeLicenseKey = tasks.register<Task>("writeLicenseKey") {
  group = "build"
  description = "Writes the license key from an environment variable to a file."

  // Find the output file
  val outputDir = rootProject.file("resources/jxbrowser")
  val licenseFile = outputDir.resolve("jxbrowser.properties")
  outputs.file(licenseFile)

  doLast {
    // Read the license key from the environment variable
    val base = System.getenv("KOKORO_KEYSTORE_DIR")
    val id = System.getenv("FLUTTER_KEYSTORE_ID")
    val name = System.getenv("FLUTTER_KEYSTORE_JXBROWSER_KEY_NAME")

    val readFile = File(base + "/" + id + "_" + name)
    if (readFile.isFile) {
      val licenseKey = readFile.readText(Charsets.UTF_8)
      licenseFile.writeText("jxbrowser.license.key=$licenseKey")
    }
  }
}

tasks.named("buildPlugin") {
  dependsOn(writeLicenseKey)
}

tasks.named("processResources") {
  dependsOn(writeLicenseKey)
}

// TODO(helin24): Find a better way to skip checking this file for tests.
tasks.withType<ProcessResources>().configureEach {
  if (name == "processTestResources") {
    // This block will only execute for the 'processTestResources' task.
    // The context here is unambiguously the task itself.
    exclude("jxbrowser/jxbrowser.properties")
  }
}

abstract class PrintVersionTask : DefaultTask() {
  @get:Input
  abstract val pluginVersion: Property<String>

  @get:Internal
  abstract val archiveFileName: Property<String>

  @TaskAction
  fun action() {
    println("Plugin Version: ${pluginVersion.get()}")
    println("Archive File Name: ${archiveFileName.get()}")
  }
}

tasks.register<PrintVersionTask>("printVersion") {
  pluginVersion.set(intellijPlatform.pluginConfiguration.version)
  val buildPluginTask = tasks.named<Zip>("buildPlugin")
  archiveFileName.set(buildPluginTask.flatMap { it.archiveFileName })
}

tasks.named<Zip>("buildPlugin") {
  val v = intellijPlatform.pluginConfiguration.version
  archiveFileName.set(v.map { versionStr ->
    if (project.hasProperty("versionedName")) {
      if (commitHash.isNotEmpty() && !versionStr.contains(commitHash)) {
        "Flutter-$versionStr-$commitHash.zip"
      } else {
        "Flutter-$versionStr.zip"
      }
    } else {
      "Flutter.zip"
    }
  })
}

// Android Studio's bundled LLDB ships a Python with an old setuptools that vulnerability scanners flag
// (CVE-2024-6345, CVE-2025-47273). Nothing in this build uses it, so remove it from the IDEs extracted into
// the IDE cache (see intellijPlatformIdesCacheEnabled in gradle.properties).
abstract class StripBundledSetuptoolsTask : DefaultTask() {
  @get:Internal
  abstract val idesDirectory: DirectoryProperty

  @get:Inject
  abstract val fileSystemOperations: FileSystemOperations

  @TaskAction
  fun action() {
    val ides = idesDirectory.asFile.orNull?.listFiles { file -> file.isDirectory } ?: return
    for (ide in ides) {
      val pythonDirs = ide.resolve("plugins/android-ndk/resources/lldb/lib")
        .listFiles { file -> file.isDirectory && file.name.startsWith("python") } ?: continue
      for (python in pythonDirs) {
        val sitePackages = python.resolve("site-packages")
        val targets = listOf("setuptools", "pkg_resources", "_distutils_hack", "distutils-precedence.pth")
          .map { sitePackages.resolve(it) } +
          sitePackages.listFiles { file -> file.name.startsWith("setuptools-") }.orEmpty() +
          python.resolve("ensurepip/_bundled").listFiles { file -> file.name.startsWith("setuptools-") }.orEmpty()
        val existing = targets.filter { it.exists() }
        if (existing.isNotEmpty()) {
          fileSystemOperations.delete { delete(existing) }
          logger.lifecycle("Removed bundled setuptools from ${ide.name}")
        }
      }
    }
  }
}

val stripBundledSetuptools = tasks.register<StripBundledSetuptoolsTask>("stripBundledSetuptools") {
  description = "Removes the setuptools bundled with Android Studio's LLDB from cached IDEs."
  idesDirectory.set(intellijPlatform.caching.ides.path)
}

// Run it before the IntelliJ Platform tasks, which track the IDE directory as an input.
tasks.named("initializeIntellijPlatformPlugin") {
  dependsOn(stripBundledSetuptools)
}
