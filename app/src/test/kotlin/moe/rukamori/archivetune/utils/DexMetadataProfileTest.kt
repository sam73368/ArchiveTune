/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.utils

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class DexMetadataProfileTest {
    private class DecodedDex(
        val key: String,
        val checksum: Int,
        val methodCount: Int,
        val hotMethods: List<Int>,
        val bitmap: ByteArray,
    )

    private fun fakeDex(classes: List<String>, methodClasses: List<Int>): ByteArray {
        val strings = classes.map { descriptor -> byteArrayOf(descriptor.length.toByte()) + descriptor.toByteArray() + byteArrayOf(0) }
        val headerSize = 0x70
        val stringIdsOff = headerSize
        val typeIdsOff = stringIdsOff + 4 * classes.size
        val methodIdsOff = typeIdsOff + 4 * classes.size
        val stringDataOff = methodIdsOff + 8 * methodClasses.size
        val size = stringDataOff + strings.sumOf { it.size }
        val buffer = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        buffer.put("dex\n035\u0000".toByteArray())
        buffer.putInt(0x38, classes.size)
        buffer.putInt(0x3C, stringIdsOff)
        buffer.putInt(0x40, classes.size)
        buffer.putInt(0x44, typeIdsOff)
        buffer.putInt(0x58, methodClasses.size)
        buffer.putInt(0x5C, methodIdsOff)
        var dataCursor = stringDataOff
        strings.forEachIndexed { index, bytes ->
            buffer.putInt(stringIdsOff + 4 * index, dataCursor)
            buffer.putInt(typeIdsOff + 4 * index, index)
            bytes.forEachIndexed { offset, value -> buffer.put(dataCursor + offset, value) }
            dataCursor += bytes.size
        }
        methodClasses.forEachIndexed { index, classIndex ->
            buffer.putShort(methodIdsOff + 8 * index, classIndex.toShort())
        }
        return buffer.array()
    }

    private fun fakeApk(dexFiles: Map<String, ByteArray>): File {
        val file = File.createTempFile("dm-test", ".apk")
        file.deleteOnExit()
        ZipOutputStream(file.outputStream()).use { zip ->
            dexFiles.forEach { (name, bytes) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    private fun profileFromDexMetadata(dexMetadata: ByteArray): ByteArray {
        ZipInputStream(ByteArrayInputStream(dexMetadata)).use { zip ->
            val entry = zip.nextEntry
            assertNotNull(entry)
            assertEquals("primary.prof", entry!!.name)
            return zip.readBytes()
        }
    }

    private fun decode(profile: ByteArray): List<DecodedDex> {
        assertArrayEquals(byteArrayOf('p'.code.toByte(), 'r'.code.toByte(), 'o'.code.toByte(), 0), profile.copyOfRange(0, 4))
        assertArrayEquals(byteArrayOf('0'.code.toByte(), '1'.code.toByte(), '0'.code.toByte(), 0), profile.copyOfRange(4, 8))
        val header = ByteBuffer.wrap(profile).order(ByteOrder.LITTLE_ENDIAN)
        val dexCount = profile[8].toInt() and 0xFF
        val uncompressedSize = header.getInt(9)
        val compressedSize = header.getInt(13)
        assertEquals(profile.size, 17 + compressedSize)
        val body = ByteArray(uncompressedSize)
        val inflater = Inflater()
        inflater.setInput(profile, 17, compressedSize)
        assertEquals(uncompressedSize, inflater.inflate(body))
        inflater.end()
        val data = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN)
        val headers =
            List(dexCount) {
                val keySize = data.short.toInt()
                val classCount = data.short.toInt()
                val hotRegion = data.int
                val checksum = data.int
                val methodCount = data.int
                val key = ByteArray(keySize).also { data.get(it) }
                listOf(String(key), classCount, hotRegion, checksum, methodCount)
            }
        val decoded =
            headers.map { values ->
                val hotRegion = values[2] as Int
                val end = data.position() + hotRegion
                val hot = ArrayList<Int>()
                var index = 0
                while (data.position() < end) {
                    index += data.short.toInt() and 0xFFFF
                    assertEquals(0, data.short.toInt())
                    hot += index
                }
                repeat(values[1] as Int) { data.short }
                val methodCount = values[4] as Int
                val bitmap = ByteArray((2 * methodCount + 7) / 8).also { data.get(it) }
                DecodedDex(values[0] as String, values[3] as Int, methodCount, hot, bitmap)
            }
        assertEquals(body.size, data.position())
        return decoded
    }

    @Test
    fun compilesOnlyTheSelectedPackages() {
        val classes = listOf("Lr8/a;", "Landroidx/media3/exoplayer/ExoPlayer;", "Lmoe/rukamori/archivetune/MainActivity;", "Lio/ktor/Client;")
        val dex = fakeDex(classes, listOf(0, 1, 2, 3, 0, 2, 1))
        val second = fakeDex(classes.reversed(), listOf(3, 0, 1))
        val apk = fakeApk(mapOf("classes.dex" to dex, "classes2.dex" to second, "assets/other.txt" to ByteArray(3)))
        val (dexMetadata, summary) = DexMetadataProfile.buildDexMetadata(apk)!!
        val decoded = decode(profileFromDexMetadata(dexMetadata))
        assertEquals(2, summary.dexCount)
        assertEquals(listOf("classes.dex", "classes2.dex"), decoded.map { it.key })
        assertEquals(listOf(0, 2, 4, 5), decoded[0].hotMethods)
        assertEquals(listOf(0, 2), decoded[1].hotMethods)
        assertEquals(7, decoded[0].methodCount)
        ZipFile(apk).use { zip ->
            assertEquals(zip.getEntry("classes.dex").crc.toInt(), decoded[0].checksum)
            assertEquals(zip.getEntry("classes2.dex").crc.toInt(), decoded[1].checksum)
        }
        val postStartupBits = (0 until 7).filter { method -> val bit = 7 + method; decoded[0].bitmap[bit / 8].toInt() shr (bit % 8) and 1 == 1 }
        assertEquals(listOf(0, 2, 4, 5), postStartupBits)
    }

    @Test
    fun writesDexMetadataForTheApkGivenByTheEnvironment() {
        val apkPath = System.getenv("DM_APK") ?: return
        val outputPath = System.getenv("DM_OUT") ?: return
        val result = DexMetadataProfile.buildDexMetadata(File(apkPath))
        assertNotNull(result)
        val (dexMetadata, summary) = result!!
        val decoded = decode(profileFromDexMetadata(dexMetadata))
        assertEquals(summary.dexCount, decoded.size)
        assertTrue(summary.hotMethods > 0)
        File(outputPath).writeBytes(dexMetadata)
        val report = ByteArrayOutputStream()
        report.write("dex=${summary.dexCount} hot=${summary.hotMethods} total=${summary.totalMethods}\n".toByteArray())
        decoded.forEach { report.write("${it.key} hot=${it.hotMethods.size} methods=${it.methodCount} checksum=${Integer.toHexString(it.checksum)}\n".toByteArray()) }
        File("$outputPath.txt").writeBytes(report.toByteArray())
    }
}
