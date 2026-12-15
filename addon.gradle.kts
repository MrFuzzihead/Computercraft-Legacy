import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test

tasks.withType<Test>().configureEach {
    useJUnitPlatform()

    // FMP-typed unit tests need the ForgeMultipart runtime classes at discovery time, so omit them when
    // -PwithoutForgeMultipart removes that runtime. The pure version-gate tests still run.
    if (project.hasProperty("withoutForgeMultipart")) {
        filter {
            excludeTestsMatching("dan200.computercraft.compat.fmp.FmpPartTest*")
        }
    }

    // The file-drop watcher has org.lwjgl:lwjgl-sdl on the test runtime classpath so that it can be
    // loaded at all; LWJGL then calls System.loadLibrary, which modern JDKs warn about. The wrappers
    // it will load do not exist here (that is the failure path the test exercises), so the warning is
    // pure noise.
    //
    // The test *JVM* is the toolchain (Java 25) even under jvmDowngrader; only the test classes are
    // downgraded to Java 8. --enable-native-access is therefore still a valid flag.
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

// ---------------------------------------------------------------------------------------------
// Strip the JVM Downgrader multi-release overlay.
//
// FML 1.7.10's JarDiscoverer feeds *every* .class entry in a mod jar to ASM 5.0.3 via
// ASMModParser. ASM 5.0.3 understands class file versions up to 52 (Java 8); anything newer makes
// it throw IllegalArgumentException, after which FML logs "Zip file ... failed to read properly, it
// will be ignored" and discards the entire mod. The mod then does not load at all -- no crash, no
// other symptom, computers simply never turn on.
//
// JVM Downgrader emits a META-INF/versions/N/ overlay that trips this. The build cannot be asked to
// omit it: an empty jvmDowngraderMultiReleaseVersions falls back to the 21,25 default, and the
// convention rejects values below 9. So multiReleaseVersions = 9 in gradle.properties keeps the
// build satisfied and the overlay is removed here instead.
//
// Removing it loses nothing for a 1.7.10 mod: downgradeJar already writes a fully downgraded copy of
// every overlay class at the jar root. Those root copies are what Java 8 would have used anyway, and
// they are semantically equivalent -- the overlay merely avoids the jvmdg API stubs for the classes
// that use Java 9+ stdlib calls (in practice only Arrays.mismatch/Arrays.equals in LuaString and the
// java.lang.Record supertype of Cobalt's records).
//
// The overlay is stripped by rewriting the finished archive rather than with a CopySpec exclude,
// because entries contributed through the JvmDowngrader task chain do not pick the pattern up
// reliably. The same pass then asserts the result, so a regression fails the build rather than
// silently shipping a mod FML will discard.
// ---------------------------------------------------------------------------------------------

// Only the archives that actually ship are rewritten and checked. "jar" and "shadowJar" are the
// pre-downgrade inputs (class file version 69) and must be left alone.
val downgradedArchives = setOf("downgradeJar", "shadeDowngradedApi", "downgradeApiJar", "reobfJar")

tasks.withType<Jar>().configureEach {
    val isDowngradedArchive = name in downgradedArchives
    val archive = archiveFile

    doLast {
        val jarFile = archive.get().asFile

        // Drop META-INF/versions/** first. Rewriting in place needs a temporary file, because the
        // source archive is open for the whole copy.
        val stripped = File(jarFile.parentFile, jarFile.name + ".stripped")
        var removed = 0
        java.util.zip.ZipFile(jarFile).use { input ->
            java.util.zip.ZipOutputStream(stripped.outputStream()).use { output ->
                input.entries().asSequence().forEach { entry ->
                    if (entry.name.startsWith("META-INF/versions/")) {
                        removed++
                    } else {
                        output.putNextEntry(java.util.zip.ZipEntry(entry.name))
                        if (!entry.isDirectory) {
                            input.getInputStream(entry).use { it.copyTo(output) }
                        }
                        output.closeEntry()
                    }
                }
            }
        }
        java.nio.file.Files.move(
            stripped.toPath(),
            jarFile.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING
        )

        if (!isDowngradedArchive) return@doLast

        // Refuse to ship anything FML's ASM 5.0.3 would reject. The class file major version is a
        // big-endian u2 at offset 6, so both bytes matter: Java 8 is 0x0034 and Java 25 is 0x0045.
        // (An earlier revision of this check only read byte 6, which is always 0x00, so it could
        // never fire. Do not simplify it back.)
        java.util.zip.ZipFile(jarFile).use { input ->
            val tooNew = input.entries().asSequence()
                .filter { it.name.endsWith(".class") }
                .mapNotNull { entry ->
                    val header = ByteArray(8)
                    val read = input.getInputStream(entry).use { it.read(header) }
                    if (read < 8 || header[0] != 0xCA.toByte() || header[1] != 0xFE.toByte()) return@mapNotNull null
                    val major = ((header[6].toInt() and 0xFF) shl 8) or (header[7].toInt() and 0xFF)
                    if (major > 52) "${entry.name} (version $major)" else null
                }
                .toList()
            check(tooNew.isEmpty()) {
                "$name contains class files newer than Java 8, which FML 1.7.10's ASM 5.0.3 cannot " +
                    "read; the mod would be silently ignored at load time: $tooNew"
            }
        }

        val remaining = java.util.zip.ZipFile(jarFile).use { input ->
            input.entries().asSequence().count { it.name.startsWith("META-INF/versions/") }
        }
        check(remaining == 0) {
            "$name still contains $remaining META-INF/versions/ entries after stripping; FML 1.7.10 " +
                "would discard the whole mod."
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Fail the build if the test suite silently executed nothing.
//
// GTNHConvention's JVMDowngraderModule re-points the test task at the JvmDowngrader output and puts
// the downgraded main classes on the runtime classpath. That is the behaviour we want: the suite
// exercises the bytecode we actually ship.
//
// The gap is that Test's @SkipWhenEmpty source input is snapshotted before the downgradeTestClasses
// task that populates it runs. In a freshly cleaned tree that input is therefore empty, Test is
// dropped as NO-SOURCE, and `check` still reports BUILD SUCCESSFUL having run zero tests. Verified
// on this tree: wiping build/tmp/downgradeTestClasses + build/classes/java/test + build/test-results
// yields BUILD SUCCESSFUL with no XML result files on the first invocation, and the full suite on
// --rerun-tasks.
//
// Only registers when the downgrader is in use, so `modern` and `jabel` builds keep exactly the
// behaviour the convention set up.
// ---------------------------------------------------------------------------------------------
val usingJvmDowngrader = providers.gradleProperty("enableModernJavaSyntax")
    .map { it.equals("jvmDowngrader", ignoreCase = true) }
    .orElse(false)

if (usingJvmDowngrader.get()) {
    // Deliberately captures only Providers (configuration-cache safe). Reading Test.state would
    // require holding the task, which the configuration cache refuses to serialize.
    val testResults = layout.buildDirectory.dir("test-results/test")
    val testHasFilters = tasks.named<Test>("test")
        .map { it.filter.includePatterns.isNotEmpty() || it.filter.excludePatterns.isNotEmpty() }

    val verifyTestSuiteExecuted = tasks.register("verifyTestSuiteExecuted") {
        group = "verification"
        description = "Fails unless the test suite actually produced results."
        dependsOn("test")
        doLast {
            // An explicit --tests/--include filter can legitimately match nothing; do not turn that
            // into a build failure.
            if (testHasFilters.get()) return@doLast

            val results = testResults.get().asFile
            val ran = results.isDirectory &&
                results.listFiles { f -> f.isFile && f.name.endsWith(".xml") }?.isNotEmpty() == true

            check(ran) {
                """
                |The test suite did not run: no results in $results.
                |This happens on the first build after build/tmp is cleared, because
                |JvmDowngrader's downgradeTestClasses has not run yet when :test's source
                |input is snapshotted, so :test is dropped with NO-SOURCE. The build would
                |otherwise report success with zero tests executed.
                |Re-run the build, or use --rerun-tasks, to execute the suite.
                """.trimMargin()
            }
        }
    }

    tasks.matching { it.name == "check" }.configureEach { dependsOn(verifyTestSuiteExecuted) }
}

// ---------------------------------------------------------------------------------------------
// Make the plain `runServer` dev task able to start this mod at all.
//
// `runServer` is RFG's Java 8 task: its classpath is the ordinary runtimeClasspath, which does not
// contain lwjgl3ify (the convention only puts that in `java17Dependencies`, which is what
// runServer17/21/25 use). This mod declares `required-after:lwjgl3ify`, and lwjgl3ify needs
// Java 17+, so `runServer` can never start it.
//
// It did not fail loudly either. Observed on `main` (enableModernJavaSyntax = modern):
//
//   [FML]: There was a problem reading the entry dan200/computercraft/ComputerCraft$Blocks.class
//          in the jar ComputerCraft-3.1.0-dev-preshadow.jar - probably a corrupt zip
//   [FML]: Zip file ComputerCraft-3.1.0-dev-preshadow.jar failed to read properly, it will be ignored
//   [fml.ModTracker]: This world was saved with mod ComputerCraft which appears to be missing
//
// The only ComputerCraft jar that task could see was the `-dev-preshadow` intermediate, whose class
// files are newer than Java 8, so JarDiscoverer discarded it and the server started *without* the
// mod. The GTNH CI workflow hardcodes `runServer`, so its "Test no errors reported during server
// run" step was green because it tested a server with no ComputerCraft on it.
//
// Forward the task to runServer25 rather than ship a dev task that silently drops the mod. This is
// safe to do: RunHotswappableMinecraftTask's `superTask` field is only a label and is never read
// anywhere in GTNHGradle, so runServer25 does not depend on runServer and there is no cycle.
// `runClient` is left alone; use runClient25.
// ---------------------------------------------------------------------------------------------
afterEvaluate {
    if (tasks.findByName("runServer25") != null) {
        tasks.named("runServer") {
            description = "Runs the modded dedicated server on Java 25 with lwjgl3ify (forwards to runServer25)"
            dependsOn("runServer25")
            // The Java 8 body must not run: it would boot a second server with no ComputerCraft on it.
            onlyIf("runServer is a no-op alias for runServer25 in this project") { false }
        }
    }
}

// =============================================================================================================
// Test harness
//
// Four layers, deliberately separate (see docs/TEST_HARNESS.md):
//   1. JUnit 5 + Mockito unit tests        -> ./gradlew test
//   2. JaCoCo report + regression floor    -> ./gradlew jacocoTestReport, enforced by `check`
//   3. In-game assertions (gameTest mod)   -> ./gradlew gameTestServer
//   4. Boot smoke test, no assertions      -> ./gradlew runServer25 -PsmokeTest   (client: runClient25)
// =============================================================================================================

// -------------------------------------------------------------------------------------------------------------
// JaCoCo
//
// The unit suite runs against the JVM Downgrader output (see verifyTestSuiteExecuted above), so the agent
// instruments the *Java 8 copies* under build/tmp/downgradeMainClasses/main, not build/classes/java/main. A JaCoCo
// class id is a CRC64 of the class file, so pointing the report at the undowngraded directory silently produces an
// empty report that still "passes". verifyCoverageReported exists to catch exactly that: it fails when the report
// carries zero covered lines, which is what a class-id mismatch looks like.
// -------------------------------------------------------------------------------------------------------------
apply(plugin = "jacoco")

project.extensions.configure(org.gradle.testing.jacoco.plugins.JacocoPluginExtension::class.java) {
    toolVersion = "0.8.16"
}

val jacocoExecFile = layout.buildDirectory.file("jacoco/test.exec").get().asFile
val downgradedMainClasses = layout.buildDirectory.dir("tmp/downgradeMainClasses/main").get().asFile
val jacocoXmlFile = layout.buildDirectory.file("reports/jacoco/test/jacocoTestReport.xml").get().asFile

// The downgraded directory still carries JvmDowngrader's multi-release overlay (META-INF/versions/9/...), which
// addon.gradle.kts strips from the shipped jars. It holds a second copy of some classes, and JaCoCo refuses a tree
// with two classes of the same name, so only the root copies are measured.
val jacocoClassTree = files(downgradedMainClasses).asFileTree.matching { exclude("META-INF/versions/**") }

tasks.withType<Test>().configureEach {
    extensions.configure(org.gradle.testing.jacoco.plugins.JacocoTaskExtension::class.java) {
        isEnabled = true
    }
    // A green build must not be able to hide a failing assertion behind a summary line.
    testLogging {
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStackTraces = true
        showCauses = true
    }
}

tasks.named<org.gradle.testing.jacoco.tasks.JacocoReport>("jacocoTestReport") {
    group = "verification"
    description = "Generates HTML and XML coverage reports from the unit test run"
    dependsOn("test")

    reports {
        xml.required.set(true)
        html.required.set(true)
        csv.required.set(false)
        xml.outputLocation.set(jacocoXmlFile)
        html.outputLocation.set(layout.buildDirectory.dir("reports/jacoco/test/html"))
    }

    classDirectories.setFrom(jacocoClassTree)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(jacocoExecFile)
}

tasks.named<org.gradle.testing.jacoco.tasks.JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    group = "verification"
    description = "Fails the build when unit test coverage drops below the recorded floor"
    dependsOn("test")

    classDirectories.setFrom(jacocoClassTree)
    sourceDirectories.setFrom(files("src/main/java"))
    executionData.setFrom(jacocoExecFile)

    violationRules {
        rule {
            // These are regression guards at the measured baseline, not targets. Measured on 2026-11-28 with the
            // full suite green: LINE 6530/19413 = 33.6%, BRANCH 3106/10740 = 28.9%. Raise them as coverage grows;
            // never lower them to make a change pass. docs/TEST_HARNESS.md records the measurement.
            limit {
                counter = "LINE"
                value = "COVEREDRATIO"
                minimum = java.math.BigDecimal("0.32")
            }
            limit {
                counter = "BRANCH"
                value = "COVEREDRATIO"
                minimum = java.math.BigDecimal("0.27")
            }
        }
    }
}

val verifyCoverageReported = tasks.register("verifyCoverageReported") {
    group = "verification"
    description = "Fails unless the JaCoCo report actually matched the classes the tests ran"
    dependsOn("jacocoTestReport")

    val xml = jacocoXmlFile
    doLast {
        check(xml.isFile) { "JaCoCo XML report missing at $xml" }
        val text = xml.readText()
        // The report-level LINE counter is the last one emitted.
        val line = Regex("<counter type=\"LINE\" missed=\"(\\d+)\" covered=\"(\\d+)\"/>").findAll(text)
            .lastOrNull() ?: error("No LINE counter in $xml; the report did not analyse any classes.")
        val covered = line.groupValues[2].toLong()
        check(covered > 0L) {
            "JaCoCo reported 0 covered lines, which means the execution data and the class files it was matched " +
                "against disagree. That happens when classDirectories points at a different copy of the classes " +
                "than the one the tests loaded: under jvmDowngrader the suite runs the Java 8 output in " +
                "build/tmp/downgradeMainClasses/main, not build/classes/java/main."
        }
    }
}

tasks.named("check") {
    dependsOn("jacocoTestCoverageVerification", verifyCoverageReported)
}

// -------------------------------------------------------------------------------------------------------------
// In-game test mod (never shipped)
//
// A second source set, on the runtime classpath only for -PgameTest / gameTestServer / -PsmokeTest. It holds a
// dev-only @Mod that asserts ComputerCraft against a real server (registries, the peripheral provider chain, a
// booted computer's attach/detach contract) and a -PsmokeTest exit hook.
//
// It is compiled to Java 8 bytecode explicitly. FML 1.7.10 scans every classpath entry with ASM 5.0.3, which
// cannot read anything above Java 8; JvmDowngrader covers the main and test source sets, not a third one, so
// without the release flag the build succeeds and FML silently skips the entry -- the game test would then report
// success having run nothing. verifyGameTestBytecode asserts the result for the same reason.
// -------------------------------------------------------------------------------------------------------------
val mainSourceSet = project.extensions.getByType(SourceSetContainer::class.java).getByName("main")
val gameTestSourceSet = project.extensions.getByType(SourceSetContainer::class.java).create("gameTest")

configurations.getByName(gameTestSourceSet.compileClasspathConfigurationName)
    .extendsFrom(configurations.getByName("compileClasspath"))
configurations.getByName(gameTestSourceSet.runtimeClasspathConfigurationName)
    .extendsFrom(configurations.getByName("runtimeClasspath"))
gameTestSourceSet.compileClasspath += mainSourceSet.output
gameTestSourceSet.runtimeClasspath += mainSourceSet.output

// A source set created here inherits Gradle's project-wide TargetJvmVersion, which under this convention is 8 (the
// jabel-era default). That makes resolution ask for Java 8 variants and fail on dependencies that only publish
// Java 17+ class files (cobalt, for one). It also has nothing to do with the bytecode we want: the attribute is a
// *consumer* variant hint for dependency resolution, while the release flag below controls what javac emits. Copy
// the value the main compile classpath uses, which the convention has already set by evaluation time.
afterEvaluate {
    val targetJvm = org.gradle.api.attributes.java.TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE
    val mainJvmVersion = configurations.getByName("compileClasspath").attributes.getAttribute(targetJvm)
    if (mainJvmVersion != null) {
        listOf(
            gameTestSourceSet.compileClasspathConfigurationName,
            gameTestSourceSet.runtimeClasspathConfigurationName
        ).forEach { name ->
            configurations.getByName(name).attributes { attribute(targetJvm, mainJvmVersion) }
        }
    }

    // RetroFuturagradle puts Minecraft and Forge on the main compile task's classpath as *task output
    // directories* (patchedMc, mcLauncher, injectedInterfaces, injectedTags) rather than in a configuration, so
    // extending gameTestCompileClasspath from compileClasspath does not bring them and javac sees no net.minecraft.*
    // at all. Copy the main task's classpath and depend on it so those directories exist before we read them.
    val mainCompile = tasks.named<JavaCompile>("compileJava")
    tasks.named<JavaCompile>(gameTestSourceSet.compileJavaTaskName).configure {
        dependsOn(mainCompile)
        classpath += mainCompile.get().classpath
    }
}

tasks.named<JavaCompile>(gameTestSourceSet.compileJavaTaskName).configure {
    // release rather than -source/-target: Gradle replaces the pair with --release, which also stops the
    // project-wide 8/8 compatibility from being passed alongside it (javac rejects the combination).
    options.release.set(8)
    options.encoding = "UTF-8"
}

val verifyGameTestBytecode = tasks.register("verifyGameTestBytecode") {
    group = "verification"
    description = "Fails unless the game-test mod is Java 8 bytecode, which FML 1.7.10's ASM 5.0.3 can read"
    dependsOn(gameTestSourceSet.classesTaskName)

    val classesDirs = gameTestSourceSet.output.classesDirs
    doLast {
        var checked = 0
        val tooNew = ArrayList<String>()
        classesDirs.files.forEach { dir ->
            if (dir.isDirectory) {
                dir.walkTopDown()
                    .filter { it.isFile && it.extension == "class" }
                    .forEach { file ->
                        checked++
                        val header = ByteArray(8)
                        val read = file.inputStream()
                            .use { it.read(header) }
                        if (read >= 8 && header[0] == 0xCA.toByte() && header[1] == 0xFE.toByte()) {
                            val major = ((header[6].toInt() and 0xFF) shl 8) or (header[7].toInt() and 0xFF)
                            if (major > 52) tooNew.add("${file.name} (version $major)")
                        }
                    }
            }
        }
        check(checked > 0) { "No game-test classes found; compileGameTestJava produced nothing." }
        check(tooNew.isEmpty()) {
            "The game-test mod contains class files newer than Java 8, which FML 1.7.10's ASM 5.0.3 cannot " +
                "read; FML would ignore the classpath entry and the in-game test would silently run nothing: " +
                tooNew
        }
    }
}

val gameTestRun = project.hasProperty("gameTest") ||
    gradle.startParameter.taskNames.any { it.contains("gameTestServer") }
val smokeTestRun = project.hasProperty("smokeTest")

if (gameTestRun || smokeTestRun) {
    val gameTestOutput = gameTestSourceSet.output
    val smokeTestDelay = (findProperty("smokeTestDelay") as String?) ?: "2000"

    tasks.withType<JavaExec>().configureEach {
        if (name.startsWith("runClient") || name.startsWith("runServer")) {
            classpath += gameTestOutput
            // A reused dev world may reference blocks from mods that are no longer installed. The in-game test is not
            // about that, so answer FML's "continue anyway?" prompt instead of blocking on stdin.
            systemProperty("fml.queryResult", "confirm")
            if (smokeTestRun) {
                systemProperty("computercraft.smokeTest", "true")
                systemProperty("computercraft.smokeTest.delay", smokeTestDelay)
            } else {
                systemProperty("computercraft.gameTest", "true")
            }
        }
    }
}

tasks.register("gameTestServer") {
    group = "verification"
    description = "Boots a dedicated server, runs the in-game game test mod, and exits with its result"
    dependsOn(tasks.named("runServer25"))
}

tasks.named("check") {
    // Compile the in-game mod as part of `check` so a broken game test cannot land; running it needs a real server
    // and is a separate task.
    dependsOn(gameTestSourceSet.classesTaskName, verifyGameTestBytecode)
}
