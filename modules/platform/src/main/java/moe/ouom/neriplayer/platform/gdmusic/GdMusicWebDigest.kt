package moe.ouom.neriplayer.platform.gdmusic

import java.util.Locale

/**
 * 国内/国际 GD Music 网页线路使用的请求签名。
 *
 * 站点 `js/crc32.min.js`（2026-12-14）的校验摘要是一个改过常量的 MD5：
 * 与标准 MD5 相比只有第 59 号常量（0x4e0811a1）被替换为 0xaeac5804。
 * 签名输入为“秒级时间前 9 位|hostname|版本号|编码后的 name 或 id”，
 * 输出取摘要后 8 位并转大写。该对象不持有任何网络资源，便于单元测试。
 */
internal object GdMusicWebDigest {
    private const val HEX = "0123456789ABCDEF"

    private val SHIFTS = intArrayOf(
        7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22, 7, 12, 17, 22,
        5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20, 5, 9, 14, 20,
        4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23, 4, 11, 16, 23,
        6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21, 6, 10, 15, 21
    )

    private val STANDARD_CONSTANTS = intArrayOf(
        -680876936, -389564586, 606105819, -1044525330, -176418897, 1200080426,
        -1473231341, -45705983, 1770035416, -1958414417, -42063, -1990404162,
        1804603682, -40341101, -1502002290, 1236535329, -165796510, -1069501632,
        643717713, -373897302, -701558691, 38016083, -660478335, -405537848,
        568446438, -1019803690, -187363961, 1163531501, -1444681467, -51403784,
        1735328473, -1926607734, -378558, -2022574463, 1839030562, -35309556,
        -1530992060, 1272893353, -155497632, -1094730640, 681279174, -358537222,
        -722521979, 76029189, -640364487, -421815835, 530742520, -995338651,
        -198630844, 1126891415, -1416354905, -57434055, 1700485571, -1894986606,
        -1051523, -2054922799, 1873313359, -30611744, -1560198380, 1309151649,
        -145523070, -1120210379, 718787259, -343485551
    )

    private val ADAPTED_CONSTANTS = STANDARD_CONSTANTS.copyOf().also {
        it[59] = 0xaeac5804.toInt()
    }

    fun defaultWebConstants(): IntArray = ADAPTED_CONSTANTS.copyOf()

    fun standardConstants(): IntArray = STANDARD_CONSTANTS.copyOf()

    /**
     * 由站点公开的 crc32.min.js 自动识别新的 MD5 常量覆盖。
     * 只接受“标准常量中缺一个、候选集中多一个”的确定场景；其余情形返回 null。
     */
    fun learnConstantsFromScript(script: String): IntArray? {
        val candidates = GdMusicWebDigestScript.extractNumericCandidates(script) ?: return null
        if (candidates.isEmpty()) return null
        val standardUnsigned = STANDARD_CONSTANTS.map { it.toLong() and 0xffffffffL }
        val standardSet = standardUnsigned.toSet()
        val missing = standardUnsigned.indices.filter { standardUnsigned[it] !in candidates }
        val extra = candidates.filter { it !in standardSet }
        return when {
            missing.isEmpty() && extra.isEmpty() -> STANDARD_CONSTANTS.copyOf()
            missing.size == 1 && extra.size == 1 -> STANDARD_CONSTANTS.copyOf().also {
                it[missing[0]] = extra[0].toInt()
            }
            else -> null
        }
    }

    fun digest(text: String, constants: IntArray = ADAPTED_CONSTANTS): String {
        val blockLength = ((text.length + 9 + 63) / 64) * 64
        val words = IntArray(blockLength / 4)
        for (i in text.indices) {
            words[i ushr 2] = words[i ushr 2] or
                ((text[i].code and 0xff) shl ((i and 3) * 8))
        }
        words[text.length ushr 2] = words[text.length ushr 2] or
            (0x80 shl ((text.length and 3) * 8))
        words[words.size - 2] = (text.length.toLong() * 8L).toInt()

        var a0 = 0x67452301
        var b0 = 0xefcdab89.toInt()
        var c0 = 0x98badcfe.toInt()
        var d0 = 0x10325476

        for (block in words.indices step 16) {
            var a = a0
            var b = b0
            var c = c0
            var d = d0
            for (i in 0 until 64) {
                val mixed: Int
                val word: Int
                when {
                    i < 16 -> {
                        mixed = (b and c) or (b.inv() and d)
                        word = i
                    }
                    i < 32 -> {
                        mixed = (d and b) or (d.inv() and c)
                        word = (5 * i + 1) and 15
                    }
                    i < 48 -> {
                        mixed = b xor c xor d
                        word = (3 * i + 5) and 15
                    }
                    else -> {
                        mixed = c xor (b or d.inv())
                        word = (7 * i) and 15
                    }
                }
                val sum = a + mixed + constants[i] + words[block + word]
                val rotated = (sum shl SHIFTS[i]) or (sum ushr (32 - SHIFTS[i]))
                a = d
                d = c
                c = b
                b += rotated
            }
            a0 += a
            b0 += b
            c0 += c
            d0 += d
        }

        val out = StringBuilder(32)
        for (word in intArrayOf(a0, b0, c0, d0)) {
            for (shift in intArrayOf(0, 8, 16, 24)) {
                val value = (word ushr shift) and 0xff
                out.append(HEX[value ushr 4])
                out.append(HEX[value and 0x0f])
            }
        }
        return out.toString().lowercase(Locale.ROOT)
    }

    fun signature(
        encoded: String,
        hostname: String,
        version: String,
        seconds: Long,
        constants: IntArray = ADAPTED_CONSTANTS
    ): String {
        val release = version.split('.').joinToString("") { it.padStart(2, '0') }
        val stamp = seconds.toString().take(9)
        val input = stamp + "|" + hostname + "|" + release + "|" + encoded
        return digest(input, constants).takeLast(8).uppercase(Locale.ROOT)
    }

    /** 对应站点的 urlEncode：encodeURIComponent 后再转义 ! ' ( ) *。 */
    fun encodeComponent(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = StringBuilder(bytes.size * 3)
        for (byte in bytes) {
            val b = byte.toInt() and 0xff
            val unreserved = (b in 0x30..0x39) || (b in 0x41..0x5a) || (b in 0x61..0x7a) ||
                b == 0x2d || b == 0x5f || b == 0x2e || b == 0x7e
            if (unreserved) {
                out.append(b.toChar())
            } else {
                out.append('%')
                out.append(HEX[b ushr 4])
                out.append(HEX[b and 0x0f])
            }
        }
        return out.toString()
    }
}
