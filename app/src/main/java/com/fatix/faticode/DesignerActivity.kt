package com.fatix.faticode

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import java.io.File
import org.w3c.dom.Document
import org.w3c.dom.Element

private val PALETTE = arrayOf("TextView", "EditText", "Button", "ImageView", "LinearLayout", "FrameLayout", "ScrollView")
private val CONTAINERS = setOf("LinearLayout", "FrameLayout", "ScrollView")
private val PROPERTIES = arrayOf("id", "layout_width", "layout_height", "text", "hint", "textSize", "textColor",
    "background", "padding", "layout_margin", "orientation", "gravity", "layout_gravity", "layout_weight")
private val SCREENS = arrayOf(360 to 640, 411 to 891, 600 to 960)

class DesignerActivity : Activity() {
    private var document: Document? = null
    private var selected: Element? = null
    private var saved = ""
    private val undo = ArrayList<String>()
    private var screen = 0
    private var landscape = false
    private var strings = mapOf<String, String>()
    private lateinit var stage: FrameLayout
    private lateinit var info: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = intent.getStringExtra("name")
        info = TextView(this).apply { setPadding(24, 8, 24, 8) }
        stage = FrameLayout(this)
        fun bar() = LinearLayout(this)
        fun LinearLayout.button(label: String, action: () -> Unit) = Button(context).also {
            it.text = label
            it.setOnClickListener { action() }
            addView(it)
        }
        val actions = bar()
        actions.button("Simpan") { save() }
        actions.button("Properti") { properties() }
        actions.button("Hapus") { remove() }
        actions.button("Undo") { revert() }
        actions.button("Ukuran") { screen = (screen + 1) % SCREENS.size; render() }
        actions.button("Putar") { landscape = !landscape; render() }
        actions.button("Kode XML") { if (current() != saved) save { code() } else code() }
        val palette = bar()
        for (tag in PALETTE) palette.button(tag) { add(tag) }.setOnLongClickListener {
            it.startDragAndDrop(null, View.DragShadowBuilder(it), tag, 0)
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            fitsSystemWindows = true
            addView(HorizontalScrollView(context).apply { addView(actions) })
            addView(HorizontalScrollView(context).apply { addView(palette) })
            addView(info)
            addView(ScrollView(context).apply { addView(stage) }, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        background({
            val text = contentResolver.openInputStream(intent.data!!)!!.use { it.readBytes().decodeToString() }
            text to LayoutXml.parse(text)
        }) { (text, parsed) ->
            val root = parsed.documentElement
            if (root.tagName == "resources" || root.tagName == "manifest" || root.tagName == "vector") {
                toast("File ini bukan layout")
                finish()
            } else {
                document = parsed
                saved = if (text.isBlank()) "" else LayoutXml.write(parsed)
                strings = loadStrings()
                stage.post { render() }
            }
        }
    }

    private fun loadStrings(): Map<String, String> = runCatching {
        val id = android.provider.DocumentsContract.getDocumentId(intent.data)
        val file = File(projectPath(id)!!.parentFile!!.parentFile, "values/strings.xml")
        LayoutXml.parse(file.readText()).documentElement.children
            .associate { "@string/${it.getAttribute("name")}" to it.textContent }
    }.getOrDefault(emptyMap())

    private fun current() = document?.let { LayoutXml.write(it) } ?: saved

    private fun dp(value: Float) = (value * resources.displayMetrics.density).toInt()

    private fun size(value: String): Int = when (value) {
        "match_parent", "fill_parent" -> -1
        "wrap_content", "" -> -2
        else -> dimension(value)
    }

    private fun dimension(value: String) = value.takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()?.let { dp(it) } ?: 0

    private fun gravity(value: String) = value.split('|').fold(0) { total, part ->
        total or when (part) {
            "center" -> Gravity.CENTER
            "center_horizontal" -> Gravity.CENTER_HORIZONTAL
            "center_vertical" -> Gravity.CENTER_VERTICAL
            "start", "left" -> Gravity.START
            "end", "right" -> Gravity.END
            "top" -> Gravity.TOP
            "bottom" -> Gravity.BOTTOM
            else -> 0
        }
    }

    private fun color(value: String) = runCatching { Color.parseColor(value) }.getOrNull()

    private fun build(element: Element): View {
        fun attr(name: String) = element.getAttribute("android:$name")
        fun text(name: String) = attr(name).let { strings[it] ?: it }
        val tag = element.tagName
        val view: View = when (tag) {
            "TextView" -> TextView(this)
            "EditText" -> EditText(this).apply { isFocusable = false; hint = text("hint") }
            "Button" -> Button(this)
            "ImageView" -> ImageView(this).apply {
                setImageResource(android.R.drawable.ic_menu_gallery)
                minimumWidth = dp(48f); minimumHeight = dp(48f)
            }
            "LinearLayout" -> LinearLayout(this).apply {
                orientation = if (attr("orientation") == "vertical") 1 else 0
                gravity = gravity(attr("gravity"))
            }
            "FrameLayout" -> FrameLayout(this)
            "ScrollView" -> ScrollView(this)
            // Library views need their own renderer; show a labelled box.
            else -> if (element.children.isNotEmpty()) LinearLayout(this).apply { orientation = 1 }
            else TextView(this).apply { text = "[${tag.substringAfterLast('.')}: tanpa pratinjau]" }
        }
        if (view is TextView && tag in PALETTE) {
            view.text = text("text")
            attr("textSize").takeWhile { it.isDigit() || it == '.' }.toFloatOrNull()?.let { view.textSize = it }
            color(attr("textColor"))?.let { view.setTextColor(it) }
            if (attr("gravity").isNotEmpty()) view.gravity = gravity(attr("gravity"))
        }
        color(attr("background"))?.let { view.setBackgroundColor(it) }
        if (attr("padding").isNotEmpty()) dimension(attr("padding")).let { view.setPadding(it, it, it, it) }
        if (view is ViewGroup) {
            view.minimumHeight = dp(40f)
            for (child in element.children) {
                if (view is ScrollView && view.childCount > 0) break
                fun a(name: String) = child.getAttribute("android:$name")
                val width = size(a("layout_width"))
                val height = size(a("layout_height"))
                val place = gravity(a("layout_gravity"))
                val params: ViewGroup.MarginLayoutParams = if (view is LinearLayout)
                    LinearLayout.LayoutParams(width, height, a("layout_weight").toFloatOrNull() ?: 0f)
                        .apply { if (place != 0) gravity = place }
                else FrameLayout.LayoutParams(width, height).apply { if (place != 0) gravity = place }
                dimension(a("layout_margin")).let { params.setMargins(it, it, it, it) }
                view.addView(build(child), params)
            }
        }
        view.foreground = GradientDrawable().apply {
            setStroke(dp(if (element === selected) 2f else 1f),
                if (element === selected) 0xFF2F7BFF.toInt() else 0x559B5CFF)
        }
        view.setOnClickListener { selected = element; render() }
        view.setOnLongClickListener {
            element !== document?.documentElement &&
                it.startDragAndDrop(null, View.DragShadowBuilder(it), element, 0)
        }
        view.setOnDragListener { _, event ->
            if (event.action == DragEvent.ACTION_DROP) {
                val item = event.localState
                // Rebuilding the views during the drop is unsafe, so apply it afterwards.
                stage.post { drop(item, element) }
            }
            true
        }
        return view
    }

    private fun render() {
        val root = document?.documentElement ?: return
        val (short, long) = SCREENS[screen]
        val width = if (landscape) long else short
        val height = if (landscape) short else long
        val scale = minOf(1f, stage.width.toFloat() / dp(width.toFloat()))
        val frame = FrameLayout(this)
        frame.setBackgroundColor(getColor(R.color.top))
        frame.addView(build(root), FrameLayout.LayoutParams(
            size(root.getAttribute("android:layout_width")), size(root.getAttribute("android:layout_height"))))
        frame.pivotX = 0f
        frame.pivotY = 0f
        frame.scaleX = scale
        frame.scaleY = scale
        stage.removeAllViews()
        stage.minimumHeight = (dp(height.toFloat()) * scale).toInt()
        stage.addView(frame, FrameLayout.LayoutParams(dp(width.toFloat()), dp(height.toFloat())))
        info.text = "${width} x $height dp. Dipilih: ${selected?.tagName ?: "tidak ada"}"
    }

    private fun change(edit: () -> Unit) {
        undo += current()
        if (undo.size > 30) undo.removeAt(0)
        edit()
        render()
    }

    private fun accepts(parent: Element) =
        parent.tagName in CONTAINERS && (parent.tagName != "ScrollView" || parent.children.isEmpty())

    private fun create(tag: String): Element = document!!.createElement(tag).apply {
        setAttribute("android:layout_width", if (tag in CONTAINERS) "match_parent" else "wrap_content")
        setAttribute("android:layout_height", "wrap_content")
        if (tag == "LinearLayout") setAttribute("android:orientation", "vertical")
        if (tag == "TextView" || tag == "Button") setAttribute("android:text", tag)
        if (tag == "EditText") setAttribute("android:hint", "Ketik di sini")
    }

    private fun add(tag: String) {
        val root = document?.documentElement ?: return
        val parent = selected?.takeIf { accepts(it) } ?: root
        if (!accepts(parent)) return toast("Pilih wadah yang masih bisa diisi")
        change { create(tag).also { parent.appendChild(it); selected = it } }
    }

    private fun drop(item: Any?, target: Element) {
        if (item !is Element && item !is String) return
        var node: org.w3c.dom.Node? = target
        while (node != null) {
            if (node === item) return
            node = node.parentNode
        }
        val into = accepts(target)
        val parent = if (into) target else target.parentNode as? Element ?: return
        if (!into && (parent.tagName == "ScrollView" || parent.tagName !in CONTAINERS)) return
        change {
            val element = item as? Element ?: create(item as String)
            if (into) parent.appendChild(element) else parent.insertBefore(element, target)
            selected = element
        }
    }

    private fun properties() {
        val element = selected ?: return toast("Ketuk komponen dulu")
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(48, 0, 48, 0) }
        val fields = PROPERTIES.map { name ->
            box.addView(TextView(this).apply { text = name })
            EditText(this).apply {
                setText(element.getAttribute("android:$name"))
                setSingleLine()
                box.addView(this)
            }
        }
        AlertDialog.Builder(this).setTitle(element.tagName).setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Terapkan") { _, _ ->
                change {
                    PROPERTIES.forEachIndexed { i, name ->
                        val value = fields[i].text.toString()
                        if (value.isEmpty()) element.removeAttribute("android:$name")
                        else element.setAttribute("android:$name", value)
                    }
                }
            }
            .setNegativeButton("Batal", null).show()
    }

    private fun remove() {
        val element = selected ?: return toast("Ketuk komponen dulu")
        val parent = element.parentNode as? Element ?: return toast("Komponen utama tidak bisa dihapus")
        change { parent.removeChild(element); selected = null }
    }

    private fun revert() {
        val previous = undo.removeLastOrNullCompat() ?: return
        document = LayoutXml.parse(previous)
        selected = null
        render()
    }

    private fun ArrayList<String>.removeLastOrNullCompat() = if (isEmpty()) null else removeAt(lastIndex)

    private fun save(after: () -> Unit = {}) {
        if (document == null) return
        val text = current()
        background({
            contentResolver.openOutputStream(intent.data!!, "wt")!!.use { it.write(text.encodeToByteArray()) }
        }) { saved = text; toast("Tersimpan"); after() }
    }

    private fun code() {
        startActivity(Intent(this, EditorActivity::class.java).setData(intent.data)
            .putExtra("name", intent.getStringExtra("name")))
        finish()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (document == null || current() == saved) return finish()
        AlertDialog.Builder(this).setMessage("Simpan perubahan?")
            .setPositiveButton("Simpan") { _, _ -> save { finish() } }
            .setNegativeButton("Buang") { _, _ -> finish() }
            .setNeutralButton("Batal", null).show()
    }
}
