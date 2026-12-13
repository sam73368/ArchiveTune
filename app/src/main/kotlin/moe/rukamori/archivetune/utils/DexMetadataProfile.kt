/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

object DexMetadataProfile {
    const val FIRST_SUPPORTED_SDK = 28
    const val LAST_SUPPORTED_SDK = 30

    private const val BASELINE_PROFILE_ENTRY = "assets/dexopt/baseline.prof"
    private const val PROFILE_ENTRY = "primary.prof"
    private val profileMagic = byteArrayOf('p'.code.toByte(), 'r'.code.toByte(), 'o'.code.toByte(), 0)
    private val profileVersionP = byteArrayOf('0'.code.toByte(), '1'.code.toByte(), '0'.code.toByte(), 0)
    private val dexEntryPattern = Regex("""classes(\d*)\.dex""")

    val compiledClassPrefixes =
        listOf(
            "Lr8/",
            "Lmoe/rukamori/",
            "Landroidx/compose/",
            "Landroidx/lifecycle/",
            "Landroidx/navigation/",
            "Landroidx/activity/",
            "Landroidx/core/",
            "Landroidx/recyclerview/",
            "Lcoil3/",
            "Lkotlinx/coroutines/",
            "Lkotlin/",
            "Ldev/chrisbanes/haze/",
        )

    fun isSupported(sdkInt: Int): Boolean = sdkInt in FIRST_SUPPORTED_SDK..LAST_SUPPORTED_SDK

    class Summary(
        val dexCount: Int,
        val hotMethods: Int,
        val totalMethods: Int,
    )

    private class DexProfile(
        val key: String,
        val checksum: Int,
        val methodCount: Int,
        val hotMethods: IntArray,
        val classes: IntArray,
        val bitmap: ByteArray,
    )

    private class BaselineDex(
        val key: String,
        val checksum: Int,
        val methodCount: Int,
        val hotMethods: IntArray,
        val classes: IntArray,
        val bitmap: ByteArray,
    )

    fun buildDexMetadata(apk: File): Pair<ByteArray, Summary>? {
        val profiles = buildProfiles(apk) ?: return null
        val profile = encodeProfile(profiles)
        val summary = Summary(profiles.size, profiles.sumOf { it.hotMethods.size }, profiles.sumOf { it.methodCount })
        return zipDexMetadata(profile) to summary
    }

    private fun buildProfiles(apk: File): List<DexProfile>? =
        ZipFile(apk).use { zip ->
            val baseline = zip.getEntry(BASELINE_PROFILE_ENTRY)?.let { entry -> runCatching { parseBaseline(zip.getInputStream(entry).use { it.readBytes() }) }.getOrNull() }.orEmpty()
            val dexEntries =
                zip
                    .entries()
                    .asSequence()
                    .filter { !it.isDirectory && dexEntryPattern.matches(it.name) }
                    .sortedBy { dexEntryPattern.matchEntire(it.name)?.groupValues?.get(1)?.toIntOrNull() ?: 1 }
                    .toList()
            if (dexEntries.isEmpty() || dexEntries.size > 255) return@use null
            dexEntries.map { entry ->
                val bytes = zip.getInputStream(entry).use { it.readBytes() }
                buildDexProfile(entry.name, entry.crc.toInt(), bytes, baseline[entry.name])
            }
        }

    private fun buildDexProfile(
        name: String,
        checksum: Int,
        dex: ByteArray,
        baseline: BaselineDex?,
    ): DexProfile {
        val header = ByteBuffer.wrap(dex).order(ByteOrder.LITTLE_ENDIAN)
        val stringIdsOff = header.getInt(0x3C)
        val typeIdsSize = header.getInt(0x40)
        val typeIdsOff = header.getInt(0x44)
        val methodIdsSize = header.getInt(0x58)
        val methodIdsOff = header.getInt(0x5C)
        val selectedTypes = BooleanArray(typeIdsSize)
        for (typeIndex in 0 until typeIdsSize) {
            val stringIndex = header.getInt(typeIdsOff + 4 * typeIndex)
            val stringDataOff = header.getInt(stringIdsOff + 4 * stringIndex)
            selectedTypes[typeIndex] = descriptorMatches(dex, stringDataOff)
        }
        val usableBaseline = baseline?.takeIf { it.checksum == checksum && it.methodCount == methodIdsSize }
        val hot = java.util.BitSet(methodIdsSize)
        usableBaseline?.hotMethods?.forEach { if (it in 0 until methodIdsSize) hot.set(it) }
        val bitmapSize = (2 * methodIdsSize + 7) / 8
        val bitmap = usableBaseline?.bitmap?.copyOf(bitmapSize) ?: ByteArray(bitmapSize)
        for (methodIndex in 0 until methodIdsSize) {
            val classIndex = header.getShort(methodIdsOff + 8 * methodIndex).toInt() and 0xFFFF
            if (classIndex < typeIdsSize && selectedTypes[classIndex]) {
                hot.set(methodIndex)
                val bit = methodIdsSize + methodIndex
                bitmap[bit / 8] = (bitmap[bit / 8].toInt() or (1 shl (bit % 8))).toByte()
            }
        }
        val hotMethods = IntArray(hot.cardinality())
        var cursor = 0
        var next = hot.nextSetBit(0)
        while (next >= 0) {
            hotMethods[cursor++] = next
            next = hot.nextSetBit(next + 1)
        }
        return DexProfile(
            key = usableBaseline?.key ?: name,
            checksum = checksum,
            methodCount = methodIdsSize,
            hotMethods = hotMethods,
            classes = usableBaseline?.classes ?: IntArray(0),
            bitmap = bitmap,
        )
    }

    private fun descriptorMatches(
        dex: ByteArray,
        stringDataOff: Int,
    ): Boolean {
        var offset = stringDataOff
        while (offset < dex.size && dex[offset].toInt() and 0x80 != 0) offset++
        offset++
        return compiledClassPrefixes.any { prefix ->
            if (offset + prefix.length > dex.size) return@any false
            prefix.indices.all { dex[offset + it] == prefix[it].code.toByte() }
        }
    }

    private fun parseBaseline(profile: ByteArray): Map<String, BaselineDex> {
        if (profile.size < 17) return emptyMap()
        if (!profile.copyOfRange(0, 4).contentEquals(profileMagic)) return emptyMap()
        if (!profile.copyOfRange(4, 8).contentEquals(profileVersionP)) return emptyMap()
        val header = ByteBuffer.wrap(profile).order(ByteOrder.LITTLE_ENDIAN)
        val dexCount = profile[8].toInt() and 0xFF
        val uncompressedSize = header.getInt(9)
        val compressedSize = header.getInt(13)
        val body = ByteArray(uncompressedSize)
        val inflater = Inflater()
        try {
            inflater.setInput(profile, 17, compressedSize)
            var read = 0
            while (read < uncompressedSize && !inflater.finished()) {
                val count = inflater.inflate(body, read, uncompressedSize - read)
                if (count == 0 && (inflater.needsInput() || inflater.needsDictionary())) break
                read += count
            }
            if (read != uncompressedSize) return emptyMap()
        } finally {
            inflater.end()
        }
        val data = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        class Header(
            val key: String,
            val classCount: Int,
            val hotRegionSize: Int,
            val checksum: Int,
            val methodCount: Int,
        )
        val headers =
            List(dexCount) {
                val keySize = data.short.toInt() and 0xFFFF
                val classCount = data.short.toInt() and 0xFFFF
                val hotRegionSize = data.int
                val checksum = data.int
                val methodCount = data.int
                val keyBytes = ByteArray(keySize).also { data.get(it) }
                Header(String(keyBytes, Charsets.UTF_8), classCount, hotRegionSize, checksum, methodCount)
            }
        return headers.associate { dexHeader ->
            val end = data.position() + dexHeader.hotRegionSize
            val hot = ArrayList<Int>()
            var methodIndex = 0
            while (data.position() < end) {
                methodIndex += data.short.toInt() and 0xFFFF
                val inlineCaches = data.short.toInt() and 0xFFFF
                check(inlineCaches == 0)
                hot += methodIndex
            }
            var classIndex = 0
            val classes = IntArray(dexHeader.classCount) { (classIndex + (data.short.toInt() and 0xFFFF)).also { classIndex = it } }
            val bitmap = ByteArray((2 * dexHeader.methodCount + 7) / 8).also { data.get(it) }
            dexHeader.key to BaselineDex(dexHeader.key, dexHeader.checksum, dexHeader.methodCount, hot.toIntArray(), classes, bitmap)
        }
    }

    private fun encodeProfile(profiles: List<DexProfile>): ByteArray {
        val body = ByteArrayOutputStream()
        val scratch = ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN)
        fun writeShort(value: Int) {
            scratch.clear()
            scratch.putShort(value.toShort())
            body.write(scratch.array(), 0, 2)
        }
        fun writeInt(value: Int) {
            scratch.clear()
            scratch.putInt(value)
            body.write(scratch.array(), 0, 4)
        }
        profiles.forEach { profile ->
            val keyBytes = profile.key.toByteArray(Charsets.UTF_8)
            writeShort(keyBytes.size)
            writeShort(profile.classes.size)
            writeInt(profile.hotMethods.size * 4)
            writeInt(profile.checksum)
            writeInt(profile.methodCount)
            body.write(keyBytes)
        }
        profiles.forEach { profile ->
            var previous = 0
            profile.hotMethods.forEach { methodIndex ->
                writeShort(methodIndex - previous)
                writeShort(0)
                previous = methodIndex
            }
            previous = 0
            profile.classes.forEach { classIndex ->
                writeShort(classIndex - previous)
                previous = classIndex
            }
            body.write(profile.bitmap)
        }
        val uncompressed = body.toByteArray()
        val deflater = Deflater(Deflater.BEST_SPEED)
        val compressed =
            try {
                deflater.setInput(uncompressed)
                deflater.finish()
                val output = ByteArrayOutputStream()
                val chunk = ByteArray(64 * 1024)
                while (!deflater.finished()) {
                    val count = deflater.deflate(chunk)
                    output.write(chunk, 0, count)
                }
                output.toByteArray()
            } finally {
                deflater.end()
            }
        val header = ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN)
        header.put(profileMagic)
        header.put(profileVersionP)
        header.put(profiles.size.toByte())
        header.putInt(uncompressed.size)
        header.putInt(compressed.size)
        return header.array() + compressed
    }

    private fun zipDexMetadata(profile: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            val entry =
                ZipEntry(PROFILE_ENTRY).apply {
                    method = ZipEntry.STORED
                    size = profile.size.toLong()
                    compressedSize = profile.size.toLong()
                    crc = CRC32().also { it.update(profile) }.value
                }
            zip.putNextEntry(entry)
            zip.write(profile)
            zip.closeEntry()
        }
        return output.toByteArray()
    }
}
