package com.example.m120

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/** Одна строка истории: формула = результат. */
data class CalcItem(val expr: String, val result: Double)

/** История калькулятора в SharedPreferences. */
class CalcHistoryStore(context: Context) {
    private val prefs = context.getSharedPreferences("calc", Context.MODE_PRIVATE)

    fun load(): List<CalcItem> = try {
        val arr = JSONArray(prefs.getString("h", "[]"))
        (0 until arr.length()).map {
            val o = arr.getJSONObject(it)
            CalcItem(o.getString("e"), o.getDouble("r"))
        }
    } catch (e: Exception) { emptyList() }

    fun save(items: List<CalcItem>) {
        val arr = JSONArray()
        items.take(50).forEach { arr.put(JSONObject().put("e", it.expr).put("r", it.result)) }
        prefs.edit().putString("h", arr.toString()).apply()
    }
}

/** Разбор выражения: + − × ÷ ( ) и десятичные числа. */
private class ExprParser(private val s: String) {
    private var pos = 0
    private fun peek() = if (pos < s.length) s[pos] else '\u0000'

    fun parse(): Double? {
        val v = expr() ?: return null
        return if (pos == s.length && v.isFinite()) v else null
    }

    private fun number(): Double? {
        val start = pos
        while (peek().isDigit() || peek() == '.') pos++
        return s.substring(start, pos).toDoubleOrNull()
    }

    private fun factor(): Double? {
        if (peek() == '-') { pos++; return factor()?.let { -it } }
        if (peek() == '(') {
            pos++
            val v = expr()
            if (peek() != ')') return null
            pos++
            return v
        }
        return number()
    }

    private fun term(): Double? {
        var v = factor() ?: return null
        while (peek() == '*' || peek() == '/') {
            val op = s[pos++]
            val r = factor() ?: return null
            if (op == '/' && r == 0.0) return null
            v = if (op == '*') v * r else v / r
        }
        return v
    }

    private fun expr(): Double? {
        var v = term() ?: return null
        while (peek() == '+' || peek() == '-') {
            val op = s[pos++]
            val r = term() ?: return null
            v = if (op == '+') v + r else v - r
        }
        return v
    }
}

/** Возвращает null, если формула неполная или с ошибкой. */
fun evalExpr(src: String): Double? {
    val s = src.replace('×', '*').replace('÷', '/').replace('−', '-').replace(',', '.')
        .replace(" ", "")
    if (s.isEmpty()) return null
    return ExprParser(s).parse()
}

private fun fmtNum(v: Double): String =
    if (v == Math.rint(v) && abs(v) < 1e9) "%.0f".format(v)
    else "%.3f".format(v).trimEnd('0').trimEnd('.', ',')

/** Готовая формула: имя, названия параметров, единица результата (0 м, 1 м², 2 м³), расчёт. */
private data class Formula(
    val name: String,
    val hint: String,
    val params: List<String>,
    val kind: Int,
    val calc: (List<Double>) -> Double?
)

private val formulas = listOf(
    Formula("Прямоугольник — площадь", "a × b", listOf("a", "b"), 1) { it[0] * it[1] },
    Formula("Прямоугольник — периметр", "2·(a + b)", listOf("a", "b"), 0) { 2 * (it[0] + it[1]) },
    Formula("Стены комнаты — площадь", "2·(a + b)·h", listOf("a", "b", "h"), 1) { 2 * (it[0] + it[1]) * it[2] },
    Formula("Треугольник — по 3 сторонам", "Герон", listOf("a", "b", "c"), 1) { v ->
        val p = (v[0] + v[1] + v[2]) / 2
        val s = p * (p - v[0]) * (p - v[1]) * (p - v[2])
        if (s > 0) sqrt(s) else null
    },
    Formula("Треугольник — основание × высота", "a·h / 2", listOf("a", "h"), 1) { it[0] * it[1] / 2 },
    Formula("Трапеция — площадь", "(a + b)/2 · h", listOf("a", "b", "h"), 1) { (it[0] + it[1]) / 2 * it[2] },
    Formula("Гипотенуза (диагональ)", "√(a² + b²)", listOf("a", "b"), 0) { sqrt(it[0] * it[0] + it[1] * it[1]) },
    Formula("Катет (высота по диагонали)", "√(c² − a²)", listOf("c", "a"), 0) { v ->
        val d = v[0] * v[0] - v[1] * v[1]
        if (d > 0) sqrt(d) else null
    },
    Formula("Круг — площадь по диаметру", "π·d² / 4", listOf("d"), 1) { PI * it[0] * it[0] / 4 },
    Formula("Цилиндр — объём", "π·d²/4 · h", listOf("d", "h"), 2) { PI * it[0] * it[0] / 4 * it[1] },
    Formula("Параллелепипед — объём", "a × b × c", listOf("a", "b", "c"), 2) { it[0] * it[1] * it[2] }
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalcScreen(
    entries: List<Entry>,                       // журнал для вставки чисел
    history: CalcHistoryStore,
    onSaveEntry: (value: Double, kind: Int, label: String) -> Unit,
    onClose: () -> Unit
) {
    var expr by remember { mutableStateOf("") }
    val items = remember { mutableStateListOf<CalcItem>().apply { addAll(history.load()) } }
    var unitSel by remember { mutableIntStateOf(0) }     // 0 без единицы, 1 м, 2 м², 3 м³
    var tab by remember { mutableIntStateOf(0) }         // 0 замеры, 1 история, 2 формулы
    val live = evalExpr(expr)

    // --- состояние вкладки «Формулы» ---
    var fIdx by remember { mutableIntStateOf(-1) }       // выбранная формула
    val slots = remember { mutableStateListOf<Double?>() }
    var slot by remember { mutableIntStateOf(0) }        // активный параметр

    fun put(t: String) { expr += t }
    fun putNumber(v: Double) {
        val last = expr.lastOrNull()
        if (last != null && (last.isDigit() || last == '.' || last == ')')) expr += "×"
        expr += fmtNum(v)
    }
    fun equals() {
        val r = evalExpr(expr) ?: return
        items.add(0, CalcItem(expr, r))
        history.save(items.toList())
        expr = fmtNum(r)
    }
    fun saveFromBoard() {
        val v = live ?: return
        // без единицы → пишем как длину с пометкой, чтобы было видно, что это просто число
        if (unitSel == 0) onSaveEntry(v, 0, "расч.: $expr")
        else onSaveEntry(v, unitSel - 1, expr)
    }
    fun pickFormula(i: Int) {
        fIdx = i
        slots.clear(); repeat(formulas[i].params.size) { slots.add(null) }
        slot = 0
    }
    fun fillSlot(v: Double) {
        if (fIdx < 0 || slot !in slots.indices) return
        slots[slot] = v
        val next = slots.indexOfFirst { it == null }
        if (next >= 0) slot = next
    }

    val measured = entries.filter { it.meters > 0 }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Калькулятор") },
            navigationIcon = { TextButton(onClick = onClose) { Text("← Назад") } },
            actions = {
                if (tab == 1) TextButton(onClick = { items.clear(); history.save(emptyList()) }) {
                    Text("Очистить")
                }
            }
        )
    }) { pad ->
        Column(Modifier.padding(pad).padding(horizontal = 12.dp).fillMaxSize()) {
            // --- табло ---
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        expr.ifEmpty { "0" },
                        fontSize = 32.sp,
                        fontFamily = FontFamily.Monospace,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        if (live != null) "= ${fmtNum(live)}" else if (expr.isEmpty()) " " else "…",
                        fontSize = 26.sp,
                        color = MaterialTheme.colorScheme.primary,
                        textAlign = TextAlign.End,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // --- единица + запись в журнал ---
            Row(
                Modifier.fillMaxWidth().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                SingleChoiceSegmentedButtonRow(Modifier.weight(1.5f)) {
                    listOf("—", "м", "м²", "м³").forEachIndexed { i, u ->
                        SegmentedButton(
                            selected = unitSel == i,
                            onClick = { unitSel = i },
                            shape = SegmentedButtonDefaults.itemShape(i, 4)
                        ) { Text(u, fontSize = 15.sp) }
                    }
                }
                Button(
                    enabled = live != null,
                    onClick = { saveFromBoard() },
                    modifier = Modifier.weight(1f).height(44.dp)
                ) { Text("В журнал", fontSize = 15.sp) }
            }

            // --- вкладки ---
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("Замеры", "История", "Формулы").forEachIndexed { i, t ->
                    SegmentedButton(
                        selected = tab == i,
                        onClick = { tab = i },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text(t) }
                }
            }

            Column(Modifier.fillMaxWidth().weight(1f).padding(vertical = 4.dp)) {
                when (tab) {
                    0 -> LazyColumn(Modifier.fillMaxWidth()) {
                        items(measured) { e ->
                            Row(
                                Modifier.fillMaxWidth().clickable { putNumber(e.meters) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(e.display(), fontSize = 18.sp, modifier = Modifier.weight(1f))
                                if (e.label.isNotBlank())
                                    Text(e.label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                            }
                        }
                    }
                    1 -> LazyColumn(Modifier.fillMaxWidth()) {
                        items(items) { h ->
                            Row(
                                Modifier.fillMaxWidth().clickable { putNumber(h.result) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    h.expr, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                                    modifier = Modifier.weight(1f)
                                )
                                Text("= ${fmtNum(h.result)}", fontSize = 18.sp, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                    else -> if (fIdx < 0) {
                        LazyColumn(Modifier.fillMaxWidth()) {
                            items(formulas.indices.toList()) { i ->
                                val f = formulas[i]
                                Row(
                                    Modifier.fillMaxWidth().clickable { pickFormula(i) }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(f.name, fontSize = 16.sp, modifier = Modifier.weight(1f))
                                    Text(f.hint, style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    } else {
                        val f = formulas[fIdx]
                        val vals = slots.toList()
                        val result = if (vals.all { it != null }) f.calc(vals.map { it!! }) else null
                        val unit = when (f.kind) { 1 -> "м²"; 2 -> "м³"; else -> "м" }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            TextButton(onClick = { fIdx = -1 }) { Text("✕ Другая") }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            f.params.forEachIndexed { i, p ->
                                FilterChip(
                                    selected = slot == i,
                                    onClick = { slot = i },
                                    label = { Text("$p = ${slots.getOrNull(i)?.let { fmtNum(it) } ?: "—"}") }
                                )
                            }
                        }
                        Row(
                            Modifier.fillMaxWidth().padding(top = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                when {
                                    result != null -> "= ${"%.3f".format(result)} $unit"
                                    vals.all { it != null } -> "Невозможно"
                                    else -> "Тапни замер для «${f.params[slot]}»"
                                },
                                fontSize = 18.sp,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.weight(1f)
                            )
                            if (live != null) OutlinedButton(onClick = { fillSlot(live) }) { Text("С табло") }
                        }
                        if (result != null) Row(
                            Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    val label = f.name + ": " +
                                            f.params.indices.joinToString(", ") { "${f.params[it]}=${fmtNum(vals[it]!!)}" }
                                    onSaveEntry(result, f.kind, label)
                                },
                                modifier = Modifier.weight(1f)
                            ) { Text("В журнал") }
                            OutlinedButton(
                                onClick = { putNumber(result); tab = 0 },
                                modifier = Modifier.weight(1f)
                            ) { Text("В формулу") }
                        }
                        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                            items(measured) { e ->
                                Row(
                                    Modifier.fillMaxWidth().clickable { fillSlot(e.meters) }.padding(vertical = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(e.display(), fontSize = 18.sp, modifier = Modifier.weight(1f))
                                    if (e.label.isNotBlank())
                                        Text(e.label, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                                }
                            }
                        }
                    }
                }
            }

            // --- клавиатура во всю ширину ---
            val keys = listOf(
                listOf("C", "(", ")", "÷"),
                listOf("7", "8", "9", "×"),
                listOf("4", "5", "6", "−"),
                listOf("1", "2", "3", "+"),
                listOf("0", ".", "←", "=")
            )
            Column(
                Modifier.fillMaxWidth().padding(bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                keys.forEach { row ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        row.forEach { k ->
                            val accent = k in listOf("=", "÷", "×", "−", "+", "C")
                            val mod = Modifier.weight(1f).height(60.dp)
                            val shape = RoundedCornerShape(14.dp)
                            val onClick = {
                                when (k) {
                                    "C" -> expr = ""
                                    "←" -> expr = expr.dropLast(1)
                                    "=" -> equals()
                                    else -> put(k)
                                }
                            }
                            if (accent) Button(
                                onClick = onClick, modifier = mod, shape = shape,
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(k, fontSize = 26.sp) }
                            else FilledTonalButton(
                                onClick = onClick, modifier = mod, shape = shape,
                                contentPadding = PaddingValues(0.dp)
                            ) { Text(k, fontSize = 26.sp) }
                        }
                    }
                }
            }
        }
    }
}