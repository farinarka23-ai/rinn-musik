import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
    id("androidx.room")
    id("app.cash.licensee")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// the beta number (gradle.properties): every beta APK gets its own version, so the phone (and its install scanner)
// sees each one as a new version
val auvalysBeta: Int = (findProperty("auvalysBeta") as String).trim().toInt()

// Akun Auvalys (docs/spec/AKUN-AUVALYS.md): the public Web client ID of the Google sign-in, from the Gradle property
// auvalysGoogleWebClientId (e.g. -PauvalysGoogleWebClientId=... or ~/.gradle/gradle.properties). Empty (the default) =
// every "Masuk dengan Google" is hidden. Only the characters of a client ID are kept, so the value cannot break the
// generated Java string.
val googleWebClientId: String =
    (findProperty("auvalysGoogleWebClientId") as String?).orEmpty().trim().filter { it.isLetterOrDigit() || it == '-' || it == '.' || it == '_' }

// The streaming API's key (X-API-Key, b65): from the Gradle property auvalysApiKey, kept OUT of the repo
// (~/.gradle/gradle.properties or -PauvalysApiKey=...), sealed into the APK as "api.key". Empty = no key is sent and the
// API answers 401, so Hi-Fi quietly falls back to YouTube. Only letters and digits are kept.
val auvalysApiKey: String =
    (findProperty("auvalysApiKey") as String?).orEmpty().trim().filter { it.isLetterOrDigit() }

// Sealed strings (docs/spec/SEAL.md): the salt of the key (gradle.properties, not secret: it is BuildConfig.SEAL_SALT in the
// APK) that app/seal/strings.txt is encrypted with. The key itself comes from the signing certificate of the variant.
val sealSalt: String =
    (findProperty("auvalysSealSalt") as String?).orEmpty().trim().also {
        require(Regex("[0-9a-f]{32}").matches(it)) { "gradle.properties needs auvalysSealSalt=<32 lower-case hex characters> (docs/spec/SEAL.md)" }
    }

@Suppress("UNCHECKED_CAST")
licensee {
    (rootProject.extra["permissiveLicences"] as List<String>).forEach { allow(it) }
    // MaterialKolor and its Material Color Utilities port only, at the pinned version: their POMs name no licence id
    // (docs/LICENCES-AUDIT.md). MaterialKolor itself is MIT (its LICENSE at tag 5.0.1); the material-color-utilities
    // module is Google's Apache-2.0 code converted to Kotlin (MaterialKolor README at tag 5.0.1, section License),
    // although its POM says MIT. Both are permissive; licenses/components.json lists each with its real licence.
    listOf("material-kolor", "material-kolor-android").forEach {
        allowDependency("com.materialkolor", it, "5.0.1") { because("MIT, LICENSE of jordond/MaterialKolor at tag 5.0.1") }
    }
    // Concentus (pure-Java Opus decoder of the engine's chord analysis): its POM names its licence only "LICENSE"; that file
    // (lostromb/concentus, the Opus codec licence) is BSD-3-Clause. licenses/components.json lists it with that licence.
    allowDependency("io.github.jaredmdobson", "concentus", "1.0.2") { because("BSD-3-Clause, LICENSE of lostromb/concentus (Opus codec licence)") }
    listOf("material-color-utilities", "material-color-utilities-android").forEach {
        allowDependency("com.materialkolor", it, "5.0.1") { because("Apache-2.0 (Google's Material Color Utilities), MaterialKolor README at tag 5.0.1") }
    }
    // the report is not bundled: the APK's notices come from licenses/ (see NoticesTask below), which uses the report
    bundleAndroidAsset.set(false)
}

/**
 * Writes the APK's one third-party notices file, `assets/licenses/NOTICES.txt`, and the index the in-app licences page
 * reads, `assets/licenses/index.json`, from `licenses/components.json`, the texts in `licenses/texts` and the licensee
 * report of the variant. The build fails when a library of the APK, a font, an image, a raw file or an asset has no
 * entry, when an entry does not list a licence its library declares, or when a text file is missing, so the notices
 * stay complete when something is added (docs/LICENCES-AUDIT.md).
 */
abstract class NoticesTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val components: RegularFileProperty

    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: DirectoryProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val report: RegularFileProperty

    /** Every file of the APK that does not come from a library: fonts, raw files, pictures, assets. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val shipped: ConfigurableFileCollection

    @get:Internal
    abstract val moduleDir: DirectoryProperty

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @Suppress("UNCHECKED_CAST")
    @TaskAction
    fun generate() {
        val base = moduleDir.get().asFile
        val textDir = texts.get().asFile
        val slurper = groovy.json.JsonSlurper()
        val spec = slurper.parse(components.get().asFile) as Map<String, Any?>
        val comps = spec["components"] as List<Map<String, Any?>>
        val shared = spec["sharedTexts"] as Map<String, String>
        val own = ((spec["own"] as Map<String, Any?>)["files"] as List<String>).toSet()
        fun strs(m: Map<String, Any?>, key: String): List<String> = (m[key] as List<*>?).orEmpty().map { it.toString() }
        fun str(m: Map<String, Any?>, key: String): String? = m[key]?.toString()
        fun glob(p: String): Regex = Regex(p.split('*').joinToString(".*") { Regex.escape(it) })
        fun read(name: String): String = File(textDir, name).readText().replace("\r\n", "\n").trimEnd() + "\n"
        val problems = ArrayList<String>()

        // 1. every library in the APK has an entry that lists each licence it declares
        val libraries = slurper.parse(report.get().asFile) as List<Map<String, Any?>>
        val libsOf = comps.associate { str(it, "id")!! to ArrayList<String>() }
        for (lib in libraries) {
            val coord = "${lib["groupId"]}:${lib["artifactId"]}"
            val matching = comps.filter { c -> strs(c, "maven").any { glob(it).matches(coord) } && strs(c, "mavenExclude").none { glob(it).matches(coord) } }
            if (matching.isEmpty()) {
                problems += "$coord:${lib["version"]} is in the APK but has no entry in licenses/components.json"
                continue
            }
            val listed = matching.flatMap { strs(it, "licences") }.toSet()
            val pomNames = matching.flatMap { strs(it, "pomLicences") }.toSet()
            (lib["spdxLicenses"] as List<Map<String, Any?>>?).orEmpty().map { it["identifier"].toString() }
                .filter { it !in listed }.forEach { problems += "$coord declares $it, which its entry does not list" }
            (lib["unknownLicenses"] as List<Map<String, Any?>>?).orEmpty().map { it["name"].toString() }
                .filter { it !in pomNames }.forEach { problems += "$coord declares the licence \"$it\": check its real licence and list it" }
            matching.forEach { libsOf.getValue(str(it, "id")!!) += "$coord:${lib["version"]}" }
        }
        // 2. every other shipped file has an entry (or is the owner's own), and every listed file exists
        val listedFiles = comps.flatMap { strs(it, "files") }.toSet() + own
        shipped.files.map { it.relativeTo(base).invariantSeparatorsPath }.filter { it !in listedFiles }
            .forEach { problems += "$it is in the APK but has no entry (a component's \"files\", or \"own\")" }
        (listedFiles + comps.flatMap { strs(it, "code") }).filter { !File(base, it).exists() }
            .forEach { problems += "$it is named in licenses/components.json but does not exist" }
        // 3. every text exists, every component says under which licence it is
        for (c in comps) {
            (strs(c, "include") + strs(c, "shared")).filter { !File(textDir, it).isFile }
                .forEach { problems += "${str(c, "id")}: licenses/texts/$it is missing" }
            strs(c, "shared").filter { it !in shared }.forEach { problems += "${str(c, "id")}: $it is not in sharedTexts" }
            if (strs(c, "licences").isEmpty() || strs(c, "include").isEmpty() && strs(c, "shared").isEmpty()) {
                problems += "${str(c, "id")}: needs \"licences\" and at least one text"
            }
        }
        if (problems.isNotEmpty()) throw GradleException("Third-party notices are incomplete:\n - " + problems.joinToString("\n - "))

        // 4. write NOTICES.txt (component sections, then each shared licence text once) and its index
        val kept = comps.filter { strs(it, "maven").isEmpty() || libsOf.getValue(str(it, "id")!!).isNotEmpty() }
        val out = StringBuilder()
        val rule = "-".repeat(78) + "\n"
        out.append("Auvalys - third-party notices\n").append("=".repeat(29)).append("\n\n")
        out.append("Rinn Musik is a modified version of Auvalys by DAPZ.DEV, free software under GPL-3.0. It contains the components listed below.\n")
        out.append("Each component stays under its own licence; the copyright lines, notices and licence texts that\n")
        out.append("these licences ask to be passed on are reproduced in full in this file.\n")
        out.append("Built for the ${variantName.get()} variant from app/licenses/components.json.\n\n")
        val sections = ArrayList<Map<String, Any?>>()
        for (c in kept) {
            val id = str(c, "id")!!
            val start = out.length
            out.append(rule).append(str(c, "name")).append("\n").append(rule)
            val licences = str(c, "licenceLabel") ?: strs(c, "licences").joinToString(", ")
            out.append("Licence: ").append(licences).append("\n")
            str(c, "use")?.let { out.append("Used for: ").append(it).append("\n") }
            str(c, "url")?.let { out.append("Project: ").append(it).append("\n") }
            str(c, "version")?.let { out.append("Version: ").append(it).append("\n") }
            strs(c, "copyright").forEach { out.append(it).append("\n") }
            val libs = libsOf.getValue(id)
            if (libs.isNotEmpty()) {
                out.append("Libraries in this app (").append(libs.size).append("):\n")
                libs.forEach { out.append("  ").append(it).append("\n") }
            }
            str(c, "note")?.let { out.append("Note: ").append(it).append("\n") }
            for (t in strs(c, "include")) out.append("\n").append(read(t))
            val sharedNames = strs(c, "shared").map { shared.getValue(it) }
            if (sharedNames.isNotEmpty()) out.append("\nFull licence text: ").append(sharedNames.joinToString(" and ")).append(", under \"Licence texts\" at the end of this file.\n")
            out.append("\n")
            val detail = str(c, "version") ?: if (libs.size == 1) libs.first().substringAfterLast(':') else "${libs.size}"
            sections += mapOf("id" to id, "name" to str(c, "name"), "group" to str(c, "group"), "licence" to licences, "detail" to detail, "libraries" to libs.size, "start" to start, "end" to out.length, "shared" to strs(c, "shared"))
        }
        out.append("=".repeat(78)).append("\nLicence texts\n").append("=".repeat(78)).append("\n\n")
        val textRanges = LinkedHashMap<String, Map<String, Any?>>()
        for (t in kept.flatMap { strs(it, "shared") }.distinct()) {
            val start = out.length
            out.append(rule).append(shared.getValue(t)).append("\n").append(rule).append("\n").append(read(t)).append("\n")
            textRanges[t] = mapOf("title" to shared.getValue(t), "start" to start, "end" to out.length)
        }
        out.append(rule).append("Trademarks\n").append(rule).append(str(spec, "trademarks")).append("\n")
        val dir = outputDir.get().asFile.resolve("licenses").apply { deleteRecursively(); mkdirs() }
        dir.resolve("NOTICES.txt").writeText(out.toString(), Charsets.UTF_8)
        val index = mapOf("variant" to variantName.get(), "components" to sections, "texts" to textRanges)
        dir.resolve("index.json").writeText(groovy.json.JsonOutput.toJson(index), Charsets.UTF_8)
        logger.lifecycle("Third-party notices: ${kept.size} components, ${libraries.size} libraries, ${out.length} characters")
    }
}

/**
 * Seals the app's strings (docs/spec/SEAL.md): reads `seal/strings.txt` (name=value lines), encrypts every value with
 * AES-GCM under a key that comes from the signing certificate of the variant, and writes `SealedBlobs.kt`, which the app
 * opens at run time (core/seal/Sealed.kt). The key is `SHA-256(salt || SHA-256(certificate DER))`; the IV of a value is
 * the first 12 bytes of `HMAC-SHA256(key, name || 0 || value)` (so the build is reproducible, and an edited value never
 * reuses the IV of the old one); the name is the associated data. A copy of the APK that is signed with another key finds
 * a key that opens nothing: the sealed strings fail closed. This hides the strings from `strings` and jadx; it is not
 * secrecy (the key comes from public data) and not protection against a hook on the running app.
 *
 * A variant with no signing configuration (the release type until a release key is set up) is sealed with a fixed test
 * key: such an APK cannot be installed unsigned, and an APK that somebody signs afterwards finds the vault closed.
 * The derivation is the same code as the app's `SealCodec` written twice (Gradle cannot see the app's sources); both are
 * pinned to the same golden vector, checked here at the start of every run and in `SealCodecTest`.
 */
abstract class SealTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val plain: RegularFileProperty

    /** Values that come from build properties, not from the file (the Google client id); an empty value is left out. */
    @get:Input
    abstract val extra: MapProperty<String, String>

    @get:Input
    abstract val salt: Property<String>

    /** The signing keystore of the variant; not set for a variant with no signing configuration. */
    @get:InputFile @get:Optional @get:PathSensitive(PathSensitivity.NONE)
    abstract val keystore: RegularFileProperty

    @get:Input @get:Optional
    abstract val alias: Property<String>

    @get:Input @get:Optional
    abstract val storeType: Property<String>

    /** Not an input, so it is never recorded; a wrong one fails the run. */
    @get:Internal
    abstract val storePassword: Property<String>

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    private fun sha256(vararg parts: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").also { md -> parts.forEach { md.update(it) } }.digest()

    private fun deriveKey(salt: String, certSha256: ByteArray): ByteArray = sha256(salt.toByteArray(Charsets.UTF_8), certSha256)

    private fun seal(key: ByteArray, name: String, value: String): String {
        val n = name.toByteArray(Charsets.UTF_8)
        val v = value.toByteArray(Charsets.UTF_8)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        val iv = mac.doFinal(n + byteArrayOf(0) + v).copyOf(12)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        c.updateAAD(n)
        return Base64.getEncoder().encodeToString(iv + c.doFinal(v))
    }

    private fun open(key: ByteArray, name: String, blob: String): String? =
        try {
            val all = Base64.getDecoder().decode(blob)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all, 0, 12))
            c.updateAAD(name.toByteArray(Charsets.UTF_8))
            String(c.doFinal(all, 12, all.size - 12), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            null
        }

    private fun hex(b: ByteArray): String = b.joinToString("") { "%02x".format(it) }

    /** The derivation against the golden vector of SealCodecTest (made once with an independent Python implementation). */
    private fun selfCheck() {
        val cert = ByteArray(64) { it.toByte() }
        val key = deriveKey("00112233445566778899aabbccddeeff", sha256(cert))
        if (hex(key) != "5563e19358e9ac3c76132fbb853955bc7d17d70087c3f1929ccc94abdc9e6350") throw GradleException("SealTask: the key derivation no longer matches the golden vector")
        val value = "golden value \u2713 https://example.invalid/a?b=c&d=e"
        val blob = seal(key, "golden.name", value)
        if (blob != "sHKx0AyPpsLmCebqYHfHtsXysnx0b5qk1XNrUDdHiraMJf8MlbV7u/vMp91zG6qkjgMtF84Sv0HgKqDGCqacD+/6z0az2pQ/Z8Bikgrv") throw GradleException("SealTask: the encryption no longer matches the golden vector")
        if (open(key, "golden.name", blob) != value) throw GradleException("SealTask: the golden blob does not open")
    }

    /** The lines of the file as name -> value; every malformed line and every repeated name is reported (with its line number). */
    private fun parse(file: File): LinkedHashMap<String, String> {
        val out = LinkedHashMap<String, String>()
        val lineOf = HashMap<String, Int>()
        val problems = ArrayList<String>()
        val nameRule = Regex("[A-Za-z][A-Za-z0-9_.]*")
        file.readText(Charsets.UTF_8).removePrefix("\uFEFF").lines().forEachIndexed { i, raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed
            val at = i + 1
            val eq = line.indexOf('=')
            val name = if (eq > 0) line.substring(0, eq).trim() else ""
            val value = if (eq > 0) line.substring(eq + 1).trim() else ""
            when {
                eq <= 0 || name.isEmpty() -> problems += "line $at: expected name=value"
                !nameRule.matches(name) -> problems += "line $at: the name \"$name\" may only have letters, digits, \".\" and \"_\", and starts with a letter"
                value.isEmpty() -> problems += "line $at: \"$name\" has no value"
                value.any { it.isISOControl() } -> problems += "line $at: the value of \"$name\" has a control character"
                name in out -> problems += "line $at: the name \"$name\" is already defined on line ${lineOf[name]}"
                else -> {
                    out[name] = value
                    lineOf[name] = at
                }
            }
        }
        if (problems.isNotEmpty()) throw GradleException("app/seal/strings.txt is not valid:\n - " + problems.joinToString("\n - "))
        return out
    }

    /** SHA-256 of the signing certificate (DER) of the keystore, or of a fixed text when the variant has no keystore. */
    private fun certificateDigest(): ByteArray {
        val file = keystore.orNull?.asFile ?: return sha256("auvalys-seal-test-key: a variant with no signing configuration".toByteArray(Charsets.UTF_8))
        val pass = (storePassword.orNull ?: throw GradleException("SealTask: the signing configuration of ${variantName.get()} has no store password")).toCharArray()
        val store =
            try {
                val type = storeType.orNull
                if (type.isNullOrBlank()) {
                    KeyStore.getInstance(file, pass)
                } else {
                    KeyStore.getInstance(type).also { ks -> file.inputStream().use { ks.load(it, pass) } }
                }
            } catch (e: Exception) {
                throw GradleException("SealTask: cannot open the signing keystore ${file.name} of ${variantName.get()} (${e.javaClass.simpleName}): check its password and type", e)
            }
        val certificate = store.getCertificate(alias.get()) ?: throw GradleException("SealTask: the keystore ${file.name} has no certificate under the alias \"${alias.get()}\"")
        return sha256(certificate.encoded)
    }

    @TaskAction
    fun generate() {
        selfCheck()
        val values = parse(plain.get().asFile)
        for ((name, value) in extra.get()) {
            if (name in values) throw GradleException("SealTask: \"$name\" comes from a build property and is also in app/seal/strings.txt")
            if (value.isNotEmpty()) values[name] = value
        }
        val key = deriveKey(salt.get(), certificateDigest())
        val blobs = values.toSortedMap().mapValues { (name, value) -> seal(key, name, value) }
        // what was made is opened again before it is written
        for ((name, blob) in blobs) if (open(key, name, blob) != values[name]) throw GradleException("SealTask: \"$name\" does not open after it was sealed")
        val fixed = keystore.orNull == null
        val src =
            buildString {
                append("// Generated by SealTask (app/build.gradle.kts) from app/seal/strings.txt for the ${variantName.get()} variant. Do not edit.\n")
                append("package com.auvalys.music.core.seal\n\n")
                append("internal object SealedBlobs {\n")
                append("    /** True for a variant with no signing configuration: it is sealed with the fixed test key. */\n")
                append("    const val FIXED_TEST_KEY: Boolean = $fixed\n\n")
                append("    val data: Map<String, String> =\n        mapOf(\n")
                for ((name, blob) in blobs) append("            \"$name\" to \"$blob\",\n")
                append("        )\n}\n")
            }
        val dir = outputDir.get().asFile.apply { deleteRecursively() }.resolve("com/auvalys/music/core/seal").apply { mkdirs() }
        dir.resolve("SealedBlobs.kt").writeText(src, Charsets.UTF_8)
        logger.lifecycle("Sealed strings: ${blobs.size} for the ${variantName.get()} variant" + if (fixed) " (fixed test key: no signing configuration)" else " (key from ${keystore.get().asFile.name}, alias ${alias.get()})")
    }
}

androidComponents {
    onVariants { variant ->
        // each beta gets its own version code above the release's
        if (variant.buildType == "preview") variant.outputs.forEach { it.versionCode.set(500 + auvalysBeta) }
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val notices =
            tasks.register<NoticesTask>("generate${cap}Notices") {
                components.set(layout.projectDirectory.file("licenses/components.json"))
                texts.set(layout.projectDirectory.dir("licenses/texts"))
                // the licensee task of the variant checks the licences first, then this task reads its report
                dependsOn("licenseeAndroid$cap")
                report.set(layout.buildDirectory.file("reports/licensee/android$cap/artifacts.json"))
                shipped.from(
                    fileTree("src/main/res") { include("font*/**", "raw*/**", "drawable*/*.png", "drawable*/*.jpg", "drawable*/*.webp", "drawable*/*.gif", "mipmap*/*.png", "mipmap*/*.webp") },
                    fileTree("src/main/assets"),
                )
                moduleDir.set(layout.projectDirectory)
                variantName.set(variant.name)
                outputDir.set(layout.buildDirectory.dir("generated/notices/${variant.name}"))
            }
        variant.sources.assets?.addGeneratedSourceDirectory(notices, NoticesTask::outputDir)
        // the sealed strings of the variant, keyed by the variant's own signing certificate (docs/spec/SEAL.md)
        val seal =
            tasks.register<SealTask>("generate${cap}Seal") {
                plain.set(layout.projectDirectory.file("seal/strings.txt"))
                salt.set(sealSalt)
                extra.put("google.client", googleWebClientId)
                extra.put("api.key", auvalysApiKey)
                if (auvalysApiKey.isEmpty()) logger.warn("auvalysApiKey is empty: this build sends no X-API-Key, Hi-Fi will get 401")
                variantName.set(variant.name)
                val signing = variant.buildType?.let { android.buildTypes.findByName(it)?.signingConfig }
                val store = signing?.storeFile
                if (signing != null && store != null) {
                    keystore.set(store)
                    alias.set(signing.keyAlias.orEmpty())
                    storePassword.set(signing.storePassword.orEmpty())
                    signing.storeType?.let { storeType.set(it) }
                    // the debug keystore is created by the build's own task when it is missing
                    dependsOn(tasks.matching { it.name == "validateSigning$cap" })
                }
                outputDir.set(layout.buildDirectory.dir("generated/seal/${variant.name}"))
            }
        variant.sources.kotlin?.addGeneratedSourceDirectory(seal, SealTask::outputDir)
    }
}

// The release key (2 Dec 2026, owner's choice): a PKCS12 keystore OUTSIDE the repo, its path, alias and password from
// ~/.gradle/gradle.properties (auvalysReleaseStoreFile / auvalysReleaseKeyAlias / auvalysReleaseStorePassword). Never in
// git. Without them the release build is not signed (and its sealed strings use the fixed test key, docs/spec/SEAL.md).
// Losing this key means the released app can never be updated again: keep its backup.
val releaseStoreFile: File? =
    (findProperty("auvalysReleaseStoreFile") as String?)?.trim()?.takeIf { it.isNotEmpty() }?.let { file(it) }?.takeIf { it.isFile }

android {
    namespace = "com.auvalys.music"
    compileSdk = 37

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = releaseStoreFile
                storeType = "pkcs12"
                keyAlias = (findProperty("auvalysReleaseKeyAlias") as String?)?.trim().orEmpty()
                storePassword = (findProperty("auvalysReleaseStorePassword") as String?)?.trim().orEmpty()
                keyPassword = storePassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.rinnmusik.app"
        minSdk = 26
        targetSdk = 36
        // the old Auralys ended at 463; the rewrite starts above it (it has had its own id since the first rename; com.auvalys.music since the rename to Auvalys)
        versionCode = 500
        versionName = "1.0.0"
        // the salt of the sealed strings (not secret); the Google client id is sealed too, no longer a BuildConfig field
        buildConfigField("String", "SEAL_SALT", "\"$sealSalt\"")
    }

    buildTypes {
        debug {
            // test builds are debug-signed: their own id, so they never collide with a release-signed install
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // the beta (shown as "5.0.0-beta.<n>"): as fast as release (R8, not debuggable) for real-feel testing, but installs
        // next to a release build and is signed with the debug key, so it can never replace a release-signed install. The
        // build type and the id keep the old name "preview" so the installed beta keeps its data.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        // the two Kuromoji jars (lyrics romanization) carry the same project files
        resources.pickFirsts += setOf("META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md", "META-INF/NOTICE.md")
        jniLibs {
            // phones only: no x86 (emulator) libraries in the APK
            excludes += setOf("lib/x86/**", "lib/x86_64/**")
            // ONNX Runtime (poster cut-out) ships for arm phones only: arm64-v8a and armeabi-v7a (DECISIONS.md item 9).
            // For testing on an x86_64 emulator only, `-PcutoutX86=true` keeps its x86_64 libraries (never for a release).
            excludes += setOf("lib/x86/libonnxruntime.so", "lib/x86/libonnxruntime4j_jni.so")
            if (providers.gradleProperty("cutoutX86").orNull != "true") excludes += setOf("lib/x86_64/libonnxruntime.so", "lib/x86_64/libonnxruntime4j_jni.so")
            // keep native libraries compressed in the APK: the inference library is large, the download stays smaller
            useLegacyPackaging = true
        }
    }

    // a developer preview of the chat look with sample messages (round b56), only in a build made with
    // -PauDevChat=true (`adb shell am start -n com.auvalys.music.preview/com.auvalys.music.feature.live.DevChatActivity`);
    // a beta or a release never has it
    if ((project.findProperty("auDevChat") as String?) == "true") {
        sourceSets.getByName("preview") {
            kotlin.srcDir("src/devchat/kotlin")
            manifest.srcFile("src/devchat/AndroidManifest.xml")
        }
    }
    // developer samples of the recap (round b57: the story, the share picture and the Rekap page with sample listening),
    // only in a build made with -PauDevRecap=true
    // (`adb shell am start -n com.auvalys.music.preview/com.auvalys.music.feature.you.RecapSamplesActivity`); a beta or a
    // release never has them
    if ((project.findProperty("auDevRecap") as String?) == "true") {
        sourceSets.getByName("preview") {
            kotlin.srcDir("src/devrecap/kotlin")
            manifest.srcFile("src/devrecap/AndroidManifest.xml")
        }
    }

    androidResources {
        // the packed cut-out model is already dense; storing it uncompressed lets it be read without inflating
        noCompress += "aumn"
        // the app speaks Indonesian (values/) and English only: the libraries' texts in some 80 other languages are
        // left out of resources.arsc, which is stored uncompressed (the libraries' English stays as their default)
        localeFilters += listOf("en", "in")
    }
}

dependencies {
    implementation(project(":engine"))

    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    implementation("androidx.compose.ui:ui:1.12.1")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.animation:animation:1.12.1")
    implementation("androidx.compose.material3:material3:1.5.0-alpha28")

    implementation("androidx.media3:media3-exoplayer:1.10.1")
    implementation("androidx.media3:media3-session:1.10.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.10.1")
    // lyrics share video: H.264 + AAC MP4 from drawn frames and a clip of the song (Apache-2.0, same version as the player)
    implementation("androidx.media3:media3-transformer:1.10.1")
    implementation("androidx.media3:media3-effect:1.10.1")

    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.2.1")

    // Liquid Glass: Kyant0/backdrop from Maven Central (Apache 2.0), not a copy from any other app
    implementation("io.github.kyant0:backdrop:2.0.1")
    // continuous (squircle) corners from the same author (Apache 2.0); already in the APK through backdrop
    implementation("io.github.kyant0:shapes:1.2.1")
    // the cover colour's swatches (Apache 2.0)
    implementation("androidx.palette:palette:1.0.0")
    // Kustom: the Material scheme generated from the picked seed colour, and the swatch scorer of the cover colour (MIT)
    implementation("com.materialkolor:material-kolor:5.0.1")
    // the Round icon style: Material Icons Rounded (Apache 2.0); R8 keeps only the icons the app names
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    // lyrics romanization: Japanese readings from the IPADIC dictionary (Kuromoji, Apache 2.0)
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // JVM tests of the pure playback and sound logic (test only, not in the app)
    testImplementation("junit:junit:4.13.2")
    // JVM tests of "Pindahkan dari Auralys" read fake old databases with SQLite (Apache 2.0; test only, never in the app)
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // PC sync QR scanner: ZXing core (Apache 2.0) on CameraX (Apache 2.0); nothing from Google Play services
    implementation("com.google.zxing:core:3.5.3")
    // Akun Auvalys: the Google sign-in opens the server's page in a Custom Tab (Apache-2.0, AndroidX). Credential
    // Manager is not used: its Google ID option (com.google.android.libraries.identity.googleid) is under the "Android
    // Software Development Kit License", which the licence check refuses, and nothing from Google Play services is added.
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-compose:1.7.0")
    // Poster cut-out: runs the MODNet portrait matting network (Apache 2.0) on the phone. ONNX Runtime is MIT.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.1")
}
