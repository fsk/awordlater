package life.awordlater

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

data class Content(val word: String, val meanings: List<String>, val synonyms: List<String>?, val language: String?)
data class Entry(val id: String, val content: Content)

@Composable
fun StudyScreen(entries: List<Entry>) {
    var recall by remember { mutableStateOf(false) }
    var revealed by remember { mutableStateOf(false) }
    var deck by remember(entries) { mutableStateOf(emptyList<Entry>()) }
    val current = deck.lastOrNull()
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
        if (current == null) {
            Text("Çalış", style = MaterialTheme.typography.headlineLarge)
            Row {
                FilterChip(!recall, { recall = false }, { Text("Hızlı Okuma") })
                Spacer(Modifier.width(8.dp))
                FilterChip(recall, { recall = true }, { Text("Hatırlama") })
            }
            if (entries.isEmpty()) Text("Önce sözlüğüne bir kelime ekle.")
            Button(onClick = { revealed = false; deck = entries.shuffled() },
                enabled = entries.isNotEmpty()) { Text("Çalışmaya Başla") }
        } else {
            TextButton(onClick = { deck = emptyList() }) { Text("Çık") }
            Column(Modifier.fillMaxSize().clickable {
                if (recall && !revealed) revealed = true
                else {
                    revealed = false
                    deck = if (deck.size > 1) deck.dropLast(1)
                    else entries.shuffled().let {
                        if (it.size > 1 && it.last().id == current.id) it.takeLast(1) + it.dropLast(1) else it
                    }
                }
            }, horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterVertically)) {
                Text(current.content.word, style = MaterialTheme.typography.headlineLarge)
                if (!recall || revealed) {
                    Text(current.content.meanings.joinToString(), style = MaterialTheme.typography.titleLarge)
                    Text(current.content.synonyms.orEmpty().joinToString())
                }
                Text(if (recall && !revealed) "Anlamı görmek için dokun" else "Sonraki kelime için dokun")
            }
        }
    }
}
