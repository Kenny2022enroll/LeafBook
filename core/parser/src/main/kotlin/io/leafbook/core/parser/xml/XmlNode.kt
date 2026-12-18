package io.leafbook.core.parser.xml

/** A node of the lenient parse tree: either an element or a run of character data. */
sealed class XmlNode {
    internal abstract var parent: XmlElement?
}

/** Character data. [isCdata] marks runs that came from a CDATA section and must not be re-decoded. */
class XmlText(val text: String, val isCdata: Boolean = false) : XmlNode() {
    internal override var parent: XmlElement? = null

    override fun toString(): String = "XmlText(\"$text\")"
}

/**
 * An element of the lenient parse tree.
 *
 * [name] is the lower-cased local name with any namespace prefix removed (`dc:title` -> `title`),
 * so lookups never depend on how a particular file spells its namespaces.
 */
class XmlElement internal constructor(
    val name: String,
    val attributes: Map<String, String>,
    internal val prefix: String? = null,
) : XmlNode() {
    private val childNodes = ArrayList<XmlNode>(4)

    /** Child nodes in document order: elements and text. */
    val children: List<XmlNode> get() = childNodes

    internal override var parent: XmlElement? = null

    internal fun add(node: XmlNode) {
        // Adjacent text runs are merged so that callers can treat each text node as a unit.
        if (node is XmlText && !node.isCdata) {
            val last = childNodes.lastOrNull()
            if (last is XmlText && !last.isCdata) {
                childNodes[childNodes.size - 1] = XmlText(last.text + node.text)
                return
            }
        }
        childNodes += node
        node.parent = this
    }

    /** Child elements in document order. */
    fun elements(): List<XmlElement> = childNodes.filterIsInstance<XmlElement>()

    /** Child elements named [name], in document order. */
    fun elements(name: String): List<XmlElement> = elements().filter { it.name == name }

    /** First child element, or null. */
    fun firstElement(): XmlElement? = childNodes.firstOrNull { it is XmlElement } as XmlElement?

    /** First child element named [name], or null. */
    fun first(name: String): XmlElement? = elements(name).firstOrNull()

    /** Every descendant element in document order (pre-order). */
    fun descendants(): Sequence<XmlElement> = sequence {
        val stack = ArrayDeque<XmlElement>()
        elements().asReversed().forEach(stack::addLast)
        while (stack.isNotEmpty()) {
            val element = stack.removeLast()
            yield(element)
            element.elements().asReversed().forEach(stack::addLast)
        }
    }

    fun descendants(name: String): Sequence<XmlElement> = descendants().filter { it.name == name }

    /**
     * Value of the attribute called [name], in lower case. A prefixed name also matches the same
     * attribute under another prefix, because prefixes are arbitrary: `epub:type` and `ops:type`
     * are one attribute. Only an exact match is made for names without a prefix.
     */
    fun attr(name: String): String? {
        attributes[name]?.let { return it }
        val colon = name.indexOf(':')
        if (colon <= 0) return null
        val suffix = name.substring(colon)
        for ((key, value) in attributes) if (key.endsWith(suffix)) return value
        return null
    }

    /** Value of the first attribute present among [names] (tried in order). */
    fun attrAny(vararg names: String): String? {
        for (name in names) attributes[name]?.let { return it }
        return null
    }

    /** Character data of all descendants, whitespace collapsed to single spaces, trimmed. */
    fun text(): String = rawText().collapseWhitespace()

    /** Character data of all descendants exactly as written. */
    fun rawText(): String {
        val out = StringBuilder()
        appendTextTo(out)
        return out.toString()
    }

    private fun appendTextTo(out: StringBuilder) {
        for (child in children) {
            when (child) {
                is XmlText -> out.append(child.text)
                is XmlElement -> child.appendTextTo(out)
            }
        }
    }

    fun classes(): Set<String> = attr("class")?.split(WHITESPACE)?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    /** Whether any of the element's class tokens equals one of [names] (case-insensitive). */
    fun hasClassAny(vararg names: String): Boolean {
        val wanted = names.mapTo(HashSet()) { it.lowercase() }
        return classes().any { it.lowercase() in wanted }
    }

    /** The chain of ancestors, innermost first. */
    fun ancestors(): Sequence<XmlElement> = sequence {
        var node = parent
        while (node != null) {
            yield(node)
            node = node.parent
        }
    }

    override fun toString(): String = "XmlElement($name ${attributes.keys})"

    private companion object {
        val WHITESPACE = Regex("\\s+")
    }
}

internal fun String.collapseWhitespace(): String {
    val s = this
    var start = 0
    val end = s.length
    while (start < end && s[start].isWhitespace()) start++
    var e = end
    while (e > start && s[e - 1].isWhitespace()) e--
    if (start == e) return ""
    val out = StringBuilder(e - start)
    var inWhitespace = false
    for (i in start until e) {
        val c = s[i]
        if (c.isWhitespace()) {
            if (!inWhitespace) out.append(' ')
            inWhitespace = true
        } else {
            out.append(c)
            inWhitespace = false
        }
    }
    return out.toString()
}
