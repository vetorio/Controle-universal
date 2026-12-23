package br.controle.ir

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.hardware.ConsumerIrManager
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.*
import org.json.JSONObject

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("ir", MODE_PRIVATE) }
    private val body by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(24, 24, 24, 48) } }
    private var remote = "Meu aparelho"
    private var codes = JSONObject()
    private var scanner: Scanner? = null

    private val layout = listOf(
        "Power|Input|Mute", "1|2|3", "4|5|6", "7|8|9", "Info|0|Guide",
        "Vol_up|Up|Ch_next", "Left|OK|Right", "Vol_dn|Down|Ch_prev",
        "Back|Home|Menu", "Rew|Play|FF", "Pause|Stop|Rec",
        "Red|Green|Yellow|Blue", "Netflix|YouTube|Prime", "Sleep|Settings|Exit")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        remote = prefs.getString("last", remote)!!
        load()
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; setBackgroundColor(Color.rgb(24, 32, 44)); addView(body) })
        draw()
    }
    override fun onStop() { super.onStop(); scanner?.stop() }

    private fun names() = prefs.all.keys.filter { it.startsWith("r:") }.map { it.drop(2) }.sorted()
    private fun load() { codes = JSONObject(prefs.getString("r:$remote", "{}")!!) }
    private fun save() { prefs.edit().putString("r:$remote", codes.toString()).putString("last", remote).apply() }

    private fun button(text: String, parent: LinearLayout, weight: Float = 0f, click: () -> Unit) = Button(this).also {
        it.text = text; it.isAllCaps = false
        it.setOnClickListener { v -> v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP); click() }
        parent.addView(it, LinearLayout.LayoutParams(if (weight > 0) 0 else -1, 140, weight))
    }
    private fun row() = LinearLayout(this).also { body.addView(it) }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun draw() {
        body.removeAllViews()
        val top = row()
        button("Aparelho: $remote", top, 2f) { choose() }
        button("Buscar próximos", top, 1f) { scanScreen() }
        val tools = row()
        button("Importar .ir", tools, 1f) {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
        }
        button("Testar Power", tools, 1f) { powerSearch(0) }
        button("Novo botão", tools, 1f) { ask("Nome do botão") { edit(it) } }
        val fixed = layout.flatMap { it.split("|") }
        for (line in layout) {
            val r = row()
            for (k in line.split("|")) key(k, r)
        }
        // botões extras vindos de arquivos importados
        codes.keys().asSequence().filter { it !in fixed }.toList().chunked(3).forEach { group ->
            val r = row(); group.forEach { key(it, r) }
        }
        body.addView(TextView(this).apply { text = "Toque envia. Segure para gravar ou trocar o código. Botões apagados ainda não têm código." })
    }
    private fun key(k: String, r: LinearLayout) {
        val b = button(k, r, 1f) { if (codes.has(k)) send(codes.getString(k)) else edit(k) }
        b.alpha = if (codes.has(k)) 1f else 0.45f
        b.setOnLongClickListener { edit(k); true }
    }
    private fun send(code: String) {
        val ir = getSystemService(CONSUMER_IR_SERVICE) as ConsumerIrManager?
        if (ir?.hasIrEmitter() != true) return toast("Emissor infravermelho não encontrado")
        runCatching { val (f, p) = Ir.encode(code); ir.transmit(f, p) }.onFailure { toast("Código inválido: ${it.message}") }
    }
    private fun ask(title: String, initial: String = "", done: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial) }
        AlertDialog.Builder(this).setTitle(title).setView(input)
            .setPositiveButton("Salvar") { _, _ -> input.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }
            .setNegativeButton("Cancelar", null).show()
    }
    private fun edit(k: String) = ask("$k: ex. NEC 04 08  ou  RAW 38000 9000 4500 …", codes.optString(k)) {
        runCatching { Ir.encode(it) }.onSuccess { _ -> codes.put(k, it); save(); draw() }
            .onFailure { e -> toast("Código inválido: ${e.message}") }
    }
    private fun choose() {
        val list = (names() + "+ Novo aparelho").toTypedArray()
        AlertDialog.Builder(this).setTitle("Aparelhos").setItems(list) { _, i ->
            if (i == list.lastIndex) ask("Nome do aparelho") { remote = it; load(); save(); draw() }
            else { remote = list[i]; load(); save(); draw() }
        }.show()
    }
    private val candidates = listOf("SAMSUNG32 07 02", "NEC 04 08", "SIRC 01 15", "RC5 00 0C", "RC5 01 0C",
        "NEC 40 12", "NECEXT EAC7 E817", "NECEXT BF00 F20D", "NEC 00 0A", "NEC 08 0B")
    private fun powerSearch(i: Int) {
        if (i >= candidates.size) return toast("Acabaram os códigos. Importe um arquivo .ir")
        send(candidates[i])
        AlertDialog.Builder(this).setTitle("Código ${i + 1} de ${candidates.size}").setMessage("O aparelho reagiu?")
            .setPositiveButton("Sim, salvar") { _, _ -> codes.put("Power", candidates[i]); save(); draw() }
            .setNeutralButton("Não, próximo") { _, _ -> powerSearch(i + 1) }
            .setNegativeButton("Parar", null).show()
    }
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        val uri = data?.data ?: return
        runCatching {
            val m = Ir.parseFlipper(contentResolver.openInputStream(uri)!!.bufferedReader().readText())
            // aproxima os nomes do arquivo aos botões da tela
            val fixed = layout.flatMap { it.split("|") }
            m.forEach { (n, c) -> codes.put(fixed.firstOrNull { it.equals(n, true) } ?: n, c) }
            save(); draw(); toast("${m.size} botões importados para $remote")
        }.onFailure { toast("Não consegui ler o arquivo") }
    }

    private fun scanScreen() {
        val perms = arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        if (perms.any { checkSelfPermission(it) != 0 }) return requestPermissions(perms, 2)
        body.removeAllViews()
        button("Voltar ao controle", body) { scanner?.stop(); scanner = null; draw() }
        button("Buscar de novo", body) { scanner?.stop(); scanScreen() }
        val views = HashMap<String, TextView>()
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(list)
        scanner = Scanner(applicationContext) { id, text ->
            views.getOrPut(id) { TextView(this).also { it.textSize = 16f; it.setPadding(8, 20, 8, 20); list.addView(it) } }.text = text
        }.also { it.start() }
    }
    override fun onRequestPermissionsResult(req: Int, p: Array<out String>, r: IntArray) {
        if (r.isNotEmpty() && r.all { it == 0 }) scanScreen() else toast("Permita Bluetooth e localização para buscar")
    }
}
