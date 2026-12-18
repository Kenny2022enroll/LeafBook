package io.leafbook.core.parser.encoding

import io.leafbook.core.common.text.CharUtils
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Guesses the character set of plain-text and XML-like byte streams.
 *
 * Byte-order marks and XML declarations settle the easy cases, UTF-8 and UTF-16 are verified
 * structurally, and everything else is decided by comparing how plausible each candidate decoding
 * is as real text (see [chooseLegacy]).
 */
object CharsetDetector {
    private const val SAMPLE_LIMIT = 64 * 1024
    private const val XML_DECLARATION_LIMIT = 1024
    private const val MIN_ZERO_BYTES = 4
    private const val MIN_ZERO_RATIO = 0.001

    /**
     * Multi-byte charsets in the order that breaks ties, Chinese first: a file that reads as
     * plain text under several of them is most likely Chinese.
     */
    private val MULTI_BYTE: List<Charset> = listOf(
        charsetOf("GB18030"),
        charsetOf("Big5"),
        charsetOf("windows-31j", "Shift_JIS"),
        charsetOf("EUC-JP"),
        charsetOf("x-windows-949", "windows-949", "EUC-KR"),
    )

    private val SINGLE_BYTE: List<Charset> = listOf(
        charsetOf("windows-1251"),
        charsetOf("windows-1252", "ISO-8859-1"),
    )

    private val UTF_16: List<Charset> = listOf(Charsets.UTF_16LE, Charsets.UTF_16BE)

    // ---- what real text looks like -----------------------------------------------------------------------

    /*
     * The most frequent characters of the two Chinese writing systems, from character frequency
     * counts of modern text. Real Chinese is dense in these – they make up four fifths of any
     * passage – while Chinese bytes decoded with the wrong charset land uniformly on thousands of
     * rarer characters instead, barely a fifth of them in this set. That gap is what tells the
     * candidates apart, and a set this large keeps it stable even for a text of a dozen characters.
     */
    private val FREQUENT_HAN = codePoints(
        "的一是不了在人有我他这个们中来上大为和国地到以说时要就出会可也你对生能而子那得于着下自之年过发后作里用道行所然家" +
            "种事成方多经么去法学如都同现当没动面起看定天分还进好小部其些主样理心她本前开但因只从想实日军者意无力它与长把" +
            "机十民第公此已工使情明性知全三又关点正业外将两高间由问很最重并物手应战向头文体政美相见被利什二等产或新己制身" +
            "果加西斯月话合回特代内信表化老给世位次度门任常先海通教儿原东声提立及比员解水名真论处走义各入几口认条平系气题" +
            "活尔更别打女变四神总何电数安少报才结反受目太量再感建务做接必场件计管期市直德资命山金指克许统区保至队形社便空" +
            "决治展马科司五基眼书非则听白却界达光放强即像难且权思王象完设式色路记南品住告类求据程北边死张该交规万取拉格望" +
            "觉术领共确传师观清今切院让识候带导争运笑飞风步改收根干造言联持组每济车亲极林服快办议往元英士证近失转夫令准布" +
            "始怎呢存未远叫台单影具罗字爱击流备兵连调深商算质团集百需价花党华城石级整府离况亚请技际约示复病息究线似官火断" +
            "的一是不了在人有我他這個們中來上大為和國地到以說時要就出會可也你對生能而子那得於著下自之年過發後作裡用道行" +
            "所然家種事成方多經麼去法學如都同現當沒動面起看定天分還進好小部其些主樣理心她本前開但因只從想實日军者意無力" +
            "它與長把機十民第公此已工使情明性知全三又關點正業外將兩高間由問很最重並物手應戰向頭文體政美相見被利什二等產" +
            "或新己制身果加西斯月話合回特代內信表化老給世位次度門任常先海通教兒原東聲提立及比員解水名真論處走義各入幾口" +
            "認條平系氣題活爾更別打女變四神總何電數安少報才結反受目太量再感建務做接必場件計管期市直德資命山金指克許統區" +
            "保至隊形社便空決治展馬科司五基眼書非則聽白卻界達光放強即像難且權思王象完設式色路記南品住告類求據程北邊死" +
            "張該交規萬取拉格望覺術領共確傳師觀清今切院讓識候帶導爭運笑飛風步改收根幹造言聯持組每濟車親極林服快辦議往" +
            "元英士證近失轉夫令準布始怎呢存未遠叫台單影具羅字愛擊流備兵連調深商算質團集百需價花黨華城石級整府離",
    )

    /** How much the share of common characters among the kanji adds to the Japanese score. */
    private const val KANJI_WEIGHT = 0.5

    /** The letters most Russian (and, with one or two, Ukrainian and Bulgarian) text is made of. */
    private val FREQUENT_CYRILLIC = codePoints("оеаинтсрвли")

    /** Characters that turn up in ordinary Western text: accents, guillemets, dashes, ellipses. */
    private val ORDINARY_WESTERN = codePoints(
        "\u00A0¡£¥§¨ª«¬¯°´µ¶·¸º»¿–—‘’“”†‡•…‰‹›€™",
    )

    private fun codePoints(text: String): Set<Int> = buildSet {
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            add(cp)
            i += Character.charCount(cp)
        }
    }

    /** The first of [names] this platform knows, or null when it knows none of them. */
    private fun charsetOf(vararg names: String): Charset =
        names.firstOrNull { runCatching { Charset.isSupported(it) }.getOrDefault(false) }
            ?.let(Charset::forName)
            ?: Charsets.ISO_8859_1

    // ---- detection ----------------------------------------------------------------------------------------

    /** Detects the charset of [bytes] and decodes all of it, dropping a leading byte-order mark. */
    fun decode(bytes: ByteArray): String {
        val text = decodeLeniently(bytes, detect(bytes))
        return if (text.startsWith('\uFEFF')) text.substring(1) else text
    }

    fun detect(bytes: ByteArray): Charset {
        byteOrderMark(bytes)?.let { return it }
        declaredEncoding(bytes)?.let { return it }

        // Must come before the UTF-8 check: mark-less UTF-16 of mostly ASCII text is made of NUL
        // bytes and ASCII, which is structurally valid UTF-8 and would decode to garbage.
        uniformZeroParity(bytes)?.let { return it }

        if (utf8IsValid(bytes, minOf(bytes.size, SAMPLE_LIMIT))) return Charsets.UTF_8
        val sample = if (bytes.size > SAMPLE_LIMIT) bytes.copyOf(SAMPLE_LIMIT - 4) else bytes
        return chooseLegacy(sample)
    }

    private fun startsWith(bytes: ByteArray, vararg signature: Int): Boolean {
        if (bytes.size < signature.size) return false
        return signature.indices.all { (bytes[it].toInt() and 0xFF) == signature[it] }
    }

    private fun byteOrderMark(bytes: ByteArray): Charset? = when {
        startsWith(bytes, 0xEF, 0xBB, 0xBF) -> Charsets.UTF_8
        startsWith(bytes, 0xFF, 0xFE, 0x00, 0x00) -> Charset.forName("UTF-32LE")
        startsWith(bytes, 0x00, 0x00, 0xFE, 0xFF) -> Charset.forName("UTF-32BE")
        startsWith(bytes, 0xFF, 0xFE) -> Charsets.UTF_16LE
        startsWith(bytes, 0xFE, 0xFF) -> Charsets.UTF_16BE
        else -> null
    }

    /**
     * `encoding="…"` of an XML declaration, which is ASCII-compatible in every XML encoding.
     * Returns null for the Unicode variants so those are still verified structurally.
     */
    private fun declaredEncoding(bytes: ByteArray): Charset? {
        if (!startsWith(bytes, '<'.code, '?'.code)) return null
        val head = String(bytes, 0, minOf(bytes.size, XML_DECLARATION_LIMIT), Charsets.ISO_8859_1)
        val match = ENCODING_ATTRIBUTE.find(head) ?: return null
        val name = match.groupValues[1]
        if (!runCatching { Charset.isSupported(name) }.getOrDefault(false)) return null
        val charset = Charset.forName(name)
        return charset.takeUnless { it in UNICODE_CHARSETS }
    }

    private val ENCODING_ATTRIBUTE = Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']")
    private val UNICODE_CHARSETS = setOf(Charsets.UTF_8, Charsets.UTF_16, Charsets.UTF_16BE, Charsets.UTF_16LE)

    /** Structural check of the first [length] bytes: lead bytes announce how many bytes follow. */
    private fun utf8IsValid(bytes: ByteArray, length: Int): Boolean {
        var i = 0
        while (i < length) {
            val lead = bytes[i].toInt() and 0xFF
            if (lead < 0x80) {
                i++
                continue
            }
            // The top nibble of the lead byte names the length of the sequence.
            val continuation = when (lead and 0xF0) {
                0xF0 -> 3
                0xE0 -> 2
                0xC0 -> 1
                else -> return false
            }
            if (i + continuation >= length) break // a sequence cut by the sample boundary is not an error
            for (k in 1..continuation) {
                if (bytes[i + k].toInt() and 0xC0 != 0x80) return false
            }
            i += continuation + 1
        }
        return true
    }

    /**
     * Byte order of UTF-16 text that carries no mark and is mostly ASCII.
     *
     * Every ASCII character in such text (spaces, newlines, digits) contributes one zero byte, the
     * high byte of its code unit, always at the same parity. Text without NUL bytes has none at
     * all, so zeros on one parity and none on the other is proof. Chinese text is not quite so
     * clean – "一" is U+4E00, so its low byte is zero too – and such files are settled by
     * [chooseLegacy] instead.
     */
    private fun uniformZeroParity(bytes: ByteArray): Charset? {
        val length = minOf(bytes.size, SAMPLE_LIMIT) and 1.inv()
        if (length < 64) return null
        var evenZeros = 0
        var oddZeros = 0
        for (i in 0 until length) {
            if (bytes[i].toInt() == 0) {
                if ((i and 1) == 0) evenZeros++ else oddZeros++
            }
        }
        val units = length / 2.0
        return when {
            evenZeros >= MIN_ZERO_BYTES && evenZeros / units >= MIN_ZERO_RATIO && oddZeros == 0 -> Charsets.UTF_16BE
            oddZeros >= MIN_ZERO_BYTES && oddZeros / units >= MIN_ZERO_RATIO && evenZeros == 0 -> Charsets.UTF_16LE
            else -> null
        }
    }

    private fun zeroBytes(bytes: ByteArray): Int {
        var zeros = 0
        for (byte in bytes) if (byte.toInt() == 0) zeros++
        return zeros
    }

    // ---- legacy charsets ----------------------------------------------------------------------------------

    private const val MAX_REPLACEMENT_SHARE = 0.02
    private const val MIN_HAN_SHARE = 0.5
    private const val MIN_FREQUENT_HAN_SHARE = 0.5
    private const val MIN_KANA_SHARE = 0.25
    private const val MIN_HANGUL_SHARE = 0.7
    private const val MIN_CYRILLIC_SHARE = 0.5
    private const val MIN_PURE_WORD_SHARE = 0.8
    private const val MIN_FREQUENT_CYRILLIC_SHARE = 0.4
    private const val MAX_ACCENTED_SHARE = 0.25
    private const val MIN_WESTERN_SHARE = 0.9

    /**
     * Picks the legacy charset under which the sample reads most like real text.
     *
     * A wrong charset hardly ever fails outright: Chinese bytes decoded as Korean make perfectly
     * valid Hangul, and French accents read as Cyrillic letters under windows-1251. So instead of
     * counting failures, every decoding is judged by how typical it is *for some script*:
     *
     *  - Chinese: mostly Han characters, about half of them among the most frequent ones;
     *  - Japanese: at least a quarter kana; Korean: mostly Hangul;
     *  - Russian: Cyrillic is the majority of all letters, words are not mixed with Latin ones,
     *    and the common letters carry their usual share;
     *  - Western: accented letters are few and the other special characters are ordinary ones.
     *
     * A decoding that is typical of no script scores nothing; the most typical one wins, and a tie
     * goes to the earlier charset.
     */
    private fun chooseLegacy(sample: ByteArray): Charset {
        var best: Charset? = null
        var bestScore = 0.0
        // NUL bytes in text that is neither UTF-8 nor marked UTF-16 mean UTF-16 without a mark.
        val withoutMark = if (zeroBytes(sample) >= MIN_ZERO_BYTES) UTF_16 else emptyList()
        for (charset in MULTI_BYTE + withoutMark + SINGLE_BYTE) {
            val score = plausibility(sample, charset, singleByte = charset in SINGLE_BYTE) ?: continue
            if (score > bestScore) {
                best = charset
                bestScore = score
            }
        }
        return best ?: if (looksDoubleByte(sample)) MULTI_BYTE.first() else SINGLE_BYTE.last()
    }

    private fun plausibility(sample: ByteArray, charset: Charset, singleByte: Boolean): Double? {
        val stats = scan(decodeLeniently(sample, charset))
        // Real text decodes cleanly; a handful of damaged bytes is tolerated.
        if (stats.replacements > stats.total * MAX_REPLACEMENT_SHARE) return null
        val specialLetters = stats.han + stats.kana + stats.hangul + stats.cyrillic + stats.latinExtended + stats.otherLetters

        if (singleByte) {
            val letters = stats.asciiLetters + specialLetters
            return when {
                stats.cyrillic >= letters * MIN_CYRILLIC_SHARE &&
                    stats.pureCyrillicWords >= stats.cyrillicWords * MIN_PURE_WORD_SHARE &&
                    stats.frequentCyrillic >= stats.cyrillic * MIN_FREQUENT_CYRILLIC_SHARE ->
                    stats.cyrillic.toDouble() / letters

                stats.latinExtended <= stats.asciiLetters * MAX_ACCENTED_SHARE + 2 &&
                    stats.western >= stats.nonAscii * MIN_WESTERN_SHARE -> 1.0

                else -> null
            }
        }

        if (specialLetters == 0L) return null
        val kanaShare = stats.kana.toDouble() / specialLetters
        val hangulShare = stats.hangul.toDouble() / specialLetters
        val frequentHanShare = if (stats.han == 0L) 0.0 else stats.frequentHan.toDouble() / stats.han
        var score = 0.0
        // Japanese kana sit at the same code positions in Chinese encodings, so a Chinese charset
        // reads them as kana too and only turns the kanji into rare characters. The kanji break the tie.
        if (kanaShare >= MIN_KANA_SHARE) score = kanaShare + KANJI_WEIGHT * frequentHanShare
        if (hangulShare >= MIN_HANGUL_SHARE) score = maxOf(score, hangulShare)
        if (stats.han >= specialLetters * MIN_HAN_SHARE && frequentHanShare >= MIN_FREQUENT_HAN_SHARE) {
            score = maxOf(score, frequentHanShare)
        }
        return score.takeIf { it > 0.0 }
    }

    private fun looksDoubleByte(sample: ByteArray): Boolean {
        var run = 0
        var longRuns = 0
        var evenRuns = 0
        for (byte in sample) {
            if (byte < 0) {
                run++
                continue
            }
            if (run >= 4) {
                longRuns++
                if ((run and 1) == 0) evenRuns++
            }
            run = 0
        }
        return longRuns > 0 && evenRuns >= longRuns * 0.9
    }

    private class TextStats {
        var total = 0L
        var replacements = 0L
        var nonAscii = 0L
        var asciiLetters = 0L
        var han = 0L
        var frequentHan = 0L
        var kana = 0L
        var hangul = 0L
        var cyrillic = 0L
        var frequentCyrillic = 0L
        var latinExtended = 0L
        var otherLetters = 0L
        var western = 0L
        var cyrillicWords = 0L
        var pureCyrillicWords = 0L
        private var runCyrillic = 0L
        private var runOther = 0L

        fun letter(cyrillic: Boolean) = if (cyrillic) runCyrillic++ else runOther++

        /** Ends the word in progress: a run of letters that contains Cyrillic is counted. */
        fun endWord() {
            if (runCyrillic > 0) {
                cyrillicWords++
                if (runOther == 0L) pureCyrillicWords++
            }
            runCyrillic = 0
            runOther = 0
        }
    }

    /** Counts, per script, what the decoded sample is made of. */
    private fun scan(text: String): TextStats {
        val stats = TextStats()
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            i += Character.charCount(cp)
            stats.total++
            when {
                cp == REPLACEMENT_CHARACTER -> {
                    stats.replacements++
                    stats.endWord()
                }
                cp < 0x80 -> {
                    val letter = cp in 'a'.code..'z'.code || cp in 'A'.code..'Z'.code
                    if (letter) {
                        stats.asciiLetters++
                        stats.letter(cyrillic = false)
                    } else {
                        stats.endWord()
                    }
                }
                else -> {
                    stats.nonAscii++
                    when (scriptOf(cp)) {
                        Script.HAN -> {
                            stats.han++
                            if (cp in FREQUENT_HAN) stats.frequentHan++
                            stats.letter(cyrillic = false)
                        }
                        Script.KANA -> {
                            stats.kana++
                            stats.letter(cyrillic = false)
                        }
                        Script.HANGUL -> {
                            stats.hangul++
                            stats.letter(cyrillic = false)
                        }
                        Script.CYRILLIC -> {
                            stats.cyrillic++
                            if (cp in FREQUENT_CYRILLIC) stats.frequentCyrillic++
                            stats.letter(cyrillic = true)
                        }
                        Script.LATIN -> {
                            stats.latinExtended++
                            stats.western++
                            stats.letter(cyrillic = false)
                        }
                        Script.OTHER_LETTER -> {
                            stats.otherLetters++
                            stats.letter(cyrillic = false)
                        }
                        Script.NONE -> {
                            stats.endWord()
                            if (cp in ORDINARY_WESTERN) stats.western++
                        }
                    }
                }
            }
        }
        stats.endWord()
        return stats
    }

    private enum class Script { HAN, KANA, HANGUL, CYRILLIC, LATIN, OTHER_LETTER, NONE }

    /**
     * Script of a non-ASCII character. Only *full-width* kana count as Japanese: the lead bytes of
     * Chinese text land on half-width kana when decoded as Shift_JIS.
     */
    private fun scriptOf(cp: Int): Script = when {
        cp in 0x3040..0x30FF || cp in 0x31F0..0x31FF -> Script.KANA
        cp in 0xAC00..0xD7A3 || cp in 0x1100..0x11FF || cp in 0x3130..0x318F -> Script.HANGUL
        CharUtils.isIdeograph(cp) -> Script.HAN
        cp in 0x0400..0x04FF -> Script.CYRILLIC
        cp in 0x00C0..0x024F && Character.isLetter(cp) -> Script.LATIN
        Character.isLetter(cp) -> Script.OTHER_LETTER
        else -> Script.NONE
    }

    private const val REPLACEMENT_CHARACTER = 0xFFFD

    private fun decodeLeniently(bytes: ByteArray, charset: Charset): String {
        val decoder = charset.newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE)
            .onUnmappableCharacter(CodingErrorAction.REPLACE)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, charset)
        }
    }
}
