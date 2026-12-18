package j5i.jianpu

import android.content.Context
import android.net.Uri
import dalvik.system.DexClassLoader
import j5i.spatial8d.audio.InferenceRuntime
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.util.function.Consumer
import java.util.function.IntConsumer

/** Loads verified plugin DEX into the host process and invokes its offline transcription entry. */
internal object JianpuPluginRunner {
    fun analyze(
        context: Context,
        entry: JianpuPluginStore.Entry,
        audioUri: Uri,
        outputDirectory: File,
        bpm: Int,
        progress: (Int) -> Unit,
    ): String {
        val loaded = prepare(context, entry)
        return invokeAnalyze(loaded, context, audioUri, outputDirectory, entry, bpm, progress)
    }

    /**
     * 带同步歌词的整曲识别入口；旧版插件没有该方法时返回 null，由调用方回退到 [analyze]。
     */
    fun analyzeWithLyrics(
        context: Context,
        entry: JianpuPluginStore.Entry,
        audioUri: Uri,
        outputDirectory: File,
        bpm: Int,
        lyricsJson: String,
        progress: (Int) -> Unit,
    ): String? {
        val loaded = prepare(context, entry)
        val method = runCatching {
            loaded.clazz.getMethod(
                "analyzeWithLyrics",
                Context::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                String::class.java,
                IntConsumer::class.java,
            )
        }.getOrNull() ?: return null
        val callback = IntConsumer { value -> progress(value) }
        return try {
            method.invoke(
                loaded.instance,
                context.applicationContext,
                audioUri.toString(),
                outputDirectory.absolutePath,
                entry.model.absolutePath,
                bpm,
                lyricsJson,
                callback,
            ) as String
        } catch (error: InvocationTargetException) {
            throw failure(error)
        }
    }

    /**
     * 优先调用插件的局部预览入口；旧版 JAR 没有该方法时直接回退到整曲识别。
     */
    fun analyzeWithPreview(
        context: Context,
        entry: JianpuPluginStore.Entry,
        audioUri: Uri,
        outputDirectory: File,
        bpm: Int,
        positionMs: Long,
        progress: (Int) -> Unit,
        preview: (String) -> Unit,
    ): String {
        val loaded = prepare(context, entry)
        val method = runCatching {
            loaded.clazz.getMethod(
                "analyzeWithPreview",
                Context::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                IntConsumer::class.java,
                Consumer::class.java,
            )
        }.getOrNull()
        if (method == null) {
            return invokeAnalyze(loaded, context, audioUri, outputDirectory, entry, bpm, progress)
        }
        val progressCallback = IntConsumer { value -> progress(value) }
        val previewCallback = Consumer<String> { value -> preview(value) }
        return try {
            method.invoke(
                loaded.instance,
                context.applicationContext,
                audioUri.toString(),
                outputDirectory.absolutePath,
                entry.model.absolutePath,
                bpm,
                positionMs,
                progressCallback,
                previewCallback,
            ) as String
        } catch (error: InvocationTargetException) {
            throw failure(error)
        }
    }

    private data class Loaded(val instance: Any, val clazz: Class<*>)

    fun eventReader(context: Context, entry: JianpuPluginStore.Entry, uri: Uri):
        ((Long, Long, () -> Unit) -> String)? {
        val loaded = prepare(context, entry)
        val method = try {
            loaded.clazz.getMethod("analyzeEvents", Context::class.java, String::class.java, String::class.java,
                Long::class.javaPrimitiveType, Long::class.javaPrimitiveType, IntConsumer::class.java)
        } catch (_: NoSuchMethodException) {
            return null
        }
        return { start, end, checkActive ->
            try {
                method.invoke(loaded.instance, context.applicationContext, uri.toString(), entry.model.absolutePath,
                    start, end, IntConsumer { checkActive() }) as String
            } catch (error: InvocationTargetException) {
                throw failure(error)
            }
        }
    }

    /**
     * 预览前沿续跑：识别以 positionMs 为锚点的一段音频，沿用已确定的 bpm / 调号。
     * 旧版插件没有该入口时返回 null。
     */
    fun analyzeSegment(
        context: Context,
        entry: JianpuPluginStore.Entry,
        audioUri: Uri,
        outputDirectory: File,
        bpm: Int,
        keyTonic: Int,
        positionMs: Long,
        progress: (Int) -> Unit,
    ): String? {
        val loaded = prepare(context, entry)
        val method = runCatching {
            loaded.clazz.getMethod(
                "analyzeSegment",
                Context::class.java,
                String::class.java,
                String::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Long::class.javaPrimitiveType,
                IntConsumer::class.java,
            )
        }.getOrNull() ?: return null
        val progressCallback = IntConsumer { value -> progress(value) }
        return try {
            method.invoke(
                loaded.instance,
                context.applicationContext,
                audioUri.toString(),
                outputDirectory.absolutePath,
                entry.model.absolutePath,
                bpm,
                keyTonic,
                positionMs,
                progressCallback,
            ) as String
        } catch (error: InvocationTargetException) {
            throw failure(error)
        }
    }

    private fun prepare(context: Context, entry: JianpuPluginStore.Entry): Loaded {
        require(InferenceRuntime.installed(context)) { "请先安装推理运行库" }
        val actual = JianpuPluginJar.inspect(entry.file)
        require(actual == entry.descriptor) { "插件签名或内容发生变化" }
        InferenceRuntime.ensureOnnxRuntime(context)
        val dex = extractDex(context, entry.file, actual.fileSha256)
        val loader = DexClassLoader(
            dex.absolutePath,
            context.codeCacheDir.absolutePath,
            null,
            JianpuPluginRunner::class.java.classLoader,
        )
        val clazz = loader.loadClass(actual.entryClass)
        require(clazz.classLoader === loader) { "插件入口无效" }
        val instance = clazz.getDeclaredConstructor().newInstance()
        return Loaded(instance, clazz)
    }

    private fun invokeAnalyze(
        loaded: Loaded,
        context: Context,
        audioUri: Uri,
        outputDirectory: File,
        entry: JianpuPluginStore.Entry,
        bpm: Int,
        progress: (Int) -> Unit,
    ): String {
        val clazz = loaded.clazz
        val method = clazz.getMethod(
            "analyze",
            Context::class.java,
            String::class.java,
            String::class.java,
            String::class.java,
            Int::class.javaPrimitiveType,
            IntConsumer::class.java,
        )
        val callback = IntConsumer { value -> progress(value) }
        return try {
            method.invoke(
                loaded.instance,
                context.applicationContext,
                audioUri.toString(),
                outputDirectory.absolutePath,
                entry.model.absolutePath,
                bpm,
                callback,
            ) as String
        } catch (error: InvocationTargetException) {
            throw failure(error)
        }
    }

    private fun failure(error: InvocationTargetException): IllegalStateException {
        val cause = error.targetException
        return IllegalStateException(cause.message ?: "简谱识别失败", cause)
    }

    private fun extractDex(context: Context, jar: File, digest: String): File {
        val directory = File(context.codeCacheDir, "jianpu-plugins").apply { mkdirs() }
        val dex = File(directory, "$digest.dex")
        if (dex.isFile && dex.length() > 0) {
            if (dex.canWrite()) check(dex.setReadOnly()) { "无法保护插件 DEX" }
            return dex
        }
        val temporary = File.createTempFile("dex-", ".tmp", directory)
        try {
            temporary.writeBytes(JianpuPluginJar.readEntry(jar, "classes.dex", 8 * 1024 * 1024))
            check(temporary.setReadOnly()) { "无法保护插件 DEX" }
            if (!temporary.renameTo(dex)) {
                temporary.copyTo(dex, overwrite = true)
                check(dex.setReadOnly()) { "无法保护插件 DEX" }
                temporary.delete()
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        return dex
    }
}
