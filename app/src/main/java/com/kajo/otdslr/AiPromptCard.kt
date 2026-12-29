package com.kajo.otdslr

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun AiPromptCard(look: String, onCopy: (String) -> Unit) {
    val prompt = AiPromptBuilder.build(look)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = Color(0xFF17191D),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(15.dp)) {
            Text("AI GENERATION PROMPT", color = Color(0xFFE8C58D), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text("Automatically adapted for $look", color = Color(0xFF9B9DA3), style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(10.dp))
            Text(prompt, color = Color(0xFFE2E0DC), style = MaterialTheme.typography.bodySmall, maxLines = 7)
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = { onCopy(prompt) },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFE8C58D), contentColor = Color(0xFF0B0C0E))
            ) {
                Text("COPY AI PROMPT", fontWeight = FontWeight.Bold)
            }
        }
    }
}
