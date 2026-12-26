package org.ecangi.agent.cleanv2.components

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import org.ecangi.agent.cleanv2.tr
import org.ecangi.agent.iaaa.cite.NumberDirection

/** Puts words in the message box for him to read and send; set by the chat screen, absent anywhere else. */
internal val LocalMessageBox = compositionLocalOf<((String) -> Unit)?> { null }

/** A fenced block of an answer: a drawing or a small tool when it is valid, otherwise the ordinary code view. */
@Composable
internal fun fencedBlockView(text: String, language: String) {
    when (val block = VisualBlock.of(text, language)) {
        is ChartSpec -> chartView(block)
        is DiagramSpec -> diagramView(block)
        is TimelineSpec -> timelineView(block)
        is CalculatorSpec -> calculatorView(block)
        is FormSpec -> formView(block)
        is CardsSpec -> cardsView(block)
        is PlacesSpec -> placesView(block)
        else -> codeBlockView(text, language)
    }
}

internal object VisualBlock {
    fun of(text: String, language: String): Any? = when (language.lowercase(java.util.Locale.ROOT)) {
        "chart" -> ChartSpec.parse(text)
        "diagram" -> DiagramSpec.parse(text)
        "mermaid" -> DiagramSpec.mermaid(text)
        "timeline" -> TimelineSpec.parse(text)
        "calculator" -> CalculatorSpec.parse(text)
        "form" -> FormSpec.parse(text)
        "cards" -> CardsSpec.parse(text)
        "places" -> PlacesSpec.parse(text)
        else -> null
    }

    private val FENCE = Regex("```([A-Za-z]+)\\n(.*?)\\n```", RegexOption.DOT_MATCHES_ALL)

    /** The same answer with every drawing told in words: for copying, sharing, printing and reading aloud. */
    fun inWords(markdown: String): String = FENCE.replace(markdown) { block ->
        of(block.groupValues[2], block.groupValues[1])?.let(::words) ?: block.value
    }

    private fun words(block: Any): String = when (block) {
        is ChartSpec -> lines(block.title, block.rows() + listOf(block.footnote()).filter { it.isNotEmpty() })
        is DiagramSpec -> lines(block.title, block.links())
        is TimelineSpec -> lines(block.title, block.events.map { it.at + ": " + it.what })
        is CalculatorSpec -> lines(block.title, block.inputs.map { it.label + ": " + it.value } + block.results
            .zip(block.compute(block.inputs.map { it.value })) { row, value -> row.label + ": " + (value ?: "—") })
        is FormSpec -> lines(block.title, block.fields.map { it.label + ": ……" })
        is CardsSpec -> lines(block.title, block.cards.map { it.inWords() })
        is PlacesSpec -> lines(block.title, block.places.map { it.search })
        else -> ""
    }

    private fun lines(title: String, rows: List<String>): String =
        (listOf(title).filter { it.isNotBlank() } + rows.map { "- $it" }).joinToString("\n")
}

@Composable
private fun card(title: String, tag: String, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(tag)
        .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(14.dp)).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title.isNotBlank()) Text(title, style = MaterialTheme.typography.titleSmall
            .copy(textDirection = TextDirection.Content))
        content()
    }
}

@Composable
internal fun timelineView(spec: TimelineSpec) = card(spec.title, "eagle-timeline") {
    spec.events.forEach { event ->
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
            Box(Modifier.padding(top = 6.dp, end = 10.dp).size(10.dp)
                .background(MaterialTheme.colorScheme.primary, CircleShape))
            Column(Modifier.weight(1f)) {
                Text(event.at, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge.copy(textDirection = TextDirection.Content))
                Text(event.what, style = MaterialTheme.typography.bodyMedium
                    .copy(textDirection = TextDirection.Content))
            }
        }
    }
}

@Composable
internal fun calculatorView(spec: CalculatorSpec) = card(spec.title, "eagle-calculator") {
    var typed by rememberSaveable(spec.toString()) { mutableStateOf(spec.inputs.map { it.value }) }
    spec.inputs.forEachIndexed { index, input ->
        OutlinedTextField(typed[index], { new -> typed = typed.toMutableList().also { it[index] = new } },
            Modifier.fillMaxWidth(), singleLine = true, label = { Text(input.label) },
            isError = CalculatorSpec.number(typed[index]) == null,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
    }
    spec.results.zip(spec.compute(typed)).forEach { (result, value) ->
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically) {
            Text(result.label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(value ?: "—", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun formView(spec: FormSpec) = card(spec.title, "eagle-form") {
    val messageBox = LocalMessageBox.current
    var answers by rememberSaveable(spec.toString()) { mutableStateOf(spec.fields.map { "" }) }
    fun answer(index: Int, value: String) { answers = answers.toMutableList().also { it[index] = value } }
    spec.fields.forEachIndexed { index, field ->
        val options = if (field.kind == FormSpec.Kind.YESNO) listOf(tr("نعم"), tr("لا")) else field.options
        if (field.kind == FormSpec.Kind.TEXT || field.kind == FormSpec.Kind.NUMBER) OutlinedTextField(answers[index],
            { answer(index, it) }, Modifier.fillMaxWidth(), label = { Text(field.label) },
            singleLine = field.kind == FormSpec.Kind.NUMBER, keyboardOptions = KeyboardOptions(
                keyboardType = if (field.kind == FormSpec.Kind.NUMBER) KeyboardType.Decimal else KeyboardType.Text))
        else Column {
            Text(field.label, style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { option -> FilterChip(selected = answers[index] == option, label = { Text(option) },
                    onClick = { answer(index, if (answers[index] == option) "" else option) }) }
            }
        }
    }
    val secret = remember(answers) { spec.holdsSecret(answers) }
    val refusal = tr("هنا رقم بطاقة أو كلمة سر. احذفها: Eagle لا يأخذ الأسرار في المحادثة.")
    if (secret) Text(refusal, Modifier.testTag("eagle-form-secret").announced(), color = MaterialTheme.colorScheme.error)
    val whyNot = WhyNot.first(answers.none { it.isNotBlank() } to tr("املأ خانة واحدة على الأقل."), secret to refusal)
    if (messageBox != null) Button(onClick = { messageBox(spec.message(answers)) }, enabled = whyNot == null, modifier = Modifier.why(whyNot)) { Text(tr("ضعها في خانة الرسالة")) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun cardsView(spec: CardsSpec) = card(spec.title, "eagle-cards") {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        spec.cards.forEach { item ->
            Column(Modifier.widthIn(min = 120.dp).semantics(mergeDescendants = true) {}
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp)).padding(12.dp)) {
                Text(item.label, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium.copy(textDirection = TextDirection.Content))
                Text(NumberDirection.keep(item.value), fontWeight = FontWeight.Bold,
                    style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Content))
                if (item.note.isNotEmpty()) Text(item.note, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall.copy(textDirection = TextDirection.Content))
            }
        }
    }
}

@Composable
internal fun placesView(spec: PlacesSpec) = card(spec.title, "eagle-places") {
    val context = LocalContext.current
    spec.places.forEach { place ->
        Column(Modifier.fillMaxWidth()) {
            Text(place.name, fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
            if (place.address.isNotEmpty()) Text(place.address,
                style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Content))
            TextButton(onClick = { openOnMap(context, place.search) }) { Text(tr("افتح على الخريطة")) }
        }
    }
}

private fun openOnMap(context: Context, search: String) {
    val map = Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + Uri.encode(search)))
    runCatching { context.startActivity(map) }.onFailure {
        Toast.makeText(context, tr("لا يوجد تطبيق خرائط على هاتفك."), Toast.LENGTH_LONG).show()
    }
}
