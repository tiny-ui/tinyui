import java.util.Properties

plugins {
    id("tinyui.kmp.library")
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    android {
        namespace = "app.tinyui.sample.shared"
        // AGP 的 KMP 库插件默认不处理 res / assets，Compose resources 在 Android 走 assets，必须打开
        androidResources { enable = true }
    }

    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "Shared"
            isStatic = true
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":compose"))
            implementation(project(":updates"))
            implementation(libs.okio)
            implementation(compose.runtime)
            implementation(libs.compose.runtime.retain)
            implementation(compose.foundation)
            implementation(libs.compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

val updateHostSnapshot = providers.gradleProperty("tinyui.updateHostSnapshot")

// 本地开发：local.properties 写 tinyui.<包名>.dev=<tinyui dev 打印的地址>，这次构建的 App 即跟随该开发服务（docs/dev-server.md）。
// 宿主用 Gradle 插件 app.tinyui 时这张表是生成的 TinyUIBuild.DEV_SERVERS；sample 不走插件（它的包由本仓的 CLI 现编），在这里生成同样的东西
val devServers = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText.map { text ->
    val local = Properties().apply { load(text.reader()) }
    listOf("sample", "sample-extra").mapNotNull { pkg -> local.getProperty("tinyui.$pkg.dev")?.let { pkg to it.trim().trimEnd('/') } }.toMap()
}.orElse(emptyMap<String, String>())
val generateSampleBuild by tasks.registering {
    val servers = devServers
    val out = layout.buildDirectory.dir("generated/sample-build")
    inputs.property("devServers", servers)
    outputs.dir(out)
    doLast {
        // the address goes into Kotlin source: scheme, host and port only, as the Gradle plugin requires of a host's
        val address = Regex("""^https?://(\[[0-9A-Fa-f:]+]|[A-Za-z0-9.-]+)(:([0-9]{1,5}))?$""")
        servers.get().forEach { (pkg, url) ->
            val port = address.matchEntire(url)?.groupValues?.get(3)
            if (port == null || (port.isNotEmpty() && port.toInt() !in 1..65535)) throw GradleException("tinyui.$pkg.dev must be the address tinyui dev prints (http://127.0.0.1:8790), got \"$url\"")
        }
        val entries = servers.get().entries.joinToString { (pkg, url) -> "\"$pkg\" to \"$url\"" }
        out.get().file("app/tinyui/sample/SampleBuild.kt").asFile.apply { parentFile.mkdirs() }.writeText(
            "package app.tinyui.sample\n\n/** Package name → the `tinyui dev` server this build follows it on; empty without the lines in local.properties. */\n" +
                "internal val DEV_SERVERS: Map<String, String> = ${if (entries.isEmpty()) "emptyMap()" else "mapOf($entries)"}\n",
        )
    }
}
kotlin.sourceSets.commonMain { kotlin.srcDir(generateSampleBuild) }

// JS 侧：pnpm 编三个包 → tinyui embed 把每个示例包编成字节码并写成内置包的样子（清单、.jsb、文案）→ 打成 Compose 资源（运行时随库）
// 两个包演示多包模型（docs/updates.md §0）：各自的 JS 工程、密钥、资源子目录
val jsPackages = mapOf("sample" to rootDir.resolve("sample/js"), "sample-extra" to rootDir.resolve("sample/js-extra"))
val cliOut = layout.buildDirectory.dir("tinyui-cli")
// what each package looks like embedded in a host: `tinyui embed` picks the files, nothing here knows which they are
val embeddedOut = layout.buildDirectory.dir("tinyui-embedded")
// maps ride along for the debug-only failure screen (docs/build-chain.md); -Ptinyui.maps=false leaves them out
val embedMaps = providers.gradleProperty("tinyui.maps").orNull != "false"
val quickjsKmpDir = (gradle as ExtensionAware).extra.properties["quickjs-kmp.dir"] as File?
val qjsc: Provider<String> = providers.gradleProperty("tinyui.qjsc")
    .orElse(providers.environmentVariable("TINYUI_QJSC"))
    .orElse(providers.provider { quickjsKmpDir?.resolve("library/build/native/host-tools/bin/qjsc-kmp")?.absolutePath })

val buildJsPackages by tasks.registering(Exec::class) {
    group = "build"
    description = "pnpm build for packages/*"
    workingDir = rootDir
    commandLine("pnpm", "run", "build")
    inputs.files(fileTree(rootDir.resolve("packages")) { include("*/src/**", "*/package.json", "*/tsconfig.json") })
    inputs.file(rootDir.resolve("tsconfig.base.json"))
    outputs.dirs(rootDir.resolve("packages/core/dist"), rootDir.resolve("packages/native/dist"), rootDir.resolve("packages/cli/dist"))
}

val buildTinyUIPages by tasks.registering {
    group = "build"
    description = "tinyui embed for every sample package"
}
val packageBuilds = jsPackages.map { (pkg, jsRoot) ->
    val name = "buildTinyUIPages" + pkg.split('-').joinToString("") { it.replaceFirstChar(Char::uppercase) }
    tasks.register<Exec>(name) {
        group = "build"
        description = "tinyui embed for ${jsRoot.relativeTo(rootDir)}"
        dependsOn(buildJsPackages)
        if (quickjsKmpDir != null) dependsOn(gradle.includedBuild("quickjs-kmp").task(":library:buildHostTools"))
        workingDir = jsRoot
        inputs.dir(jsRoot.resolve("src"))
        inputs.file(jsRoot.resolve("tinyui.config.json"))
        inputs.files(fileTree(jsRoot.resolve("i18n"))).withPropertyName("i18n")
        inputs.files(buildJsPackages.map { it.outputs.files })
        inputs.property("qjsc", qjsc.orElse(""))
        inputs.property("maps", embedMaps)
        val dist = cliOut.map { it.dir(pkg) }
        val out = embeddedOut.map { it.dir(pkg) }
        outputs.dir(dist).withPropertyName("dist")
        outputs.dir(out).withPropertyName("embedded")
        val args = mutableListOf(
            "node", rootDir.resolve("packages/cli/dist/bin.js").path, "embed",
            "--root", jsRoot.path, "--dist", dist.get().asFile.path, "--out", out.get().asFile.path,
        )
        if (embedMaps) args += "--maps"
        qjsc.orNull?.let { args += listOf("--qjsc", it) }
        commandLine(args)
    }.also { buildTinyUIPages.configure { dependsOn(it) } }
}

// one resource subdirectory per package (docs/updates.md §3): files/tinyui/<pkg>/
val tinyUIResourcesRoot = layout.buildDirectory.dir("tinyui-resources")
val collectTinyUIResources by tasks.registering(Sync::class) {
    jsPackages.keys.forEachIndexed { i, pkg ->
        dependsOn(packageBuilds[i])
        from(embeddedOut.map { it.dir(pkg) }) { into("files/tinyui/$pkg") }
    }
    // the whole root is synced, so a package directory from an earlier layout does not linger
    into(tinyUIResourcesRoot)
}

// Compose's assets copy never deletes what an earlier build produced: a removed page would stay in the APK
tasks.matching { it.name.startsWith("copy") && it.name.endsWith("ComposeResourcesToAndroidAssets") }.configureEach {
    doFirst { outputs.files.forEach { it.deleteRecursively() } }
}

compose.resources {
    packageOfResClass = "app.tinyui.sample.res"
    customDirectory("commonMain", layout.dir(collectTinyUIResources.map { it.destinationDir }))
}

// HostSnapshotTest compares against tinyui-host/ here, -Ptinyui.updateHostSnapshot makes it write instead;
// EmbeddedPackageTest reads the packages this build embeds
tasks.withType<Test>().configureEach {
    inputs.files(layout.projectDirectory.dir("tinyui-host")).withPropertyName("hostSnapshots")
    updateHostSnapshot.orNull?.let { systemProperty("tinyui.updateHostSnapshot", "true") }
    dependsOn(collectTinyUIResources)
    inputs.dir(tinyUIResourcesRoot).withPropertyName("embeddedPackages")
    val embedded = tinyUIResourcesRoot.map { it.dir("files/tinyui").asFile.path }
    doFirst { systemProperty("tinyui.embedded", embedded.get()) }
}
