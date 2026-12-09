package com.example.ui.screens

import android.content.Intent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import com.example.ui.components.AsyncResourceImage
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.SessionWithSegments
import com.example.ui.theme.AmberGold
import com.example.ui.theme.AmberGoldSoft
import com.example.ui.theme.CinemaSurface
import com.example.ui.theme.CinemaSurfaceHigh
import com.example.ui.theme.CoralError
import com.example.ui.theme.IceCyan
import com.example.ui.theme.IvoryText
import com.example.ui.theme.SlateBorder
import com.example.ui.theme.SlateMuted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    sessions: List<SessionWithSegments>,
    formatSrt: (SessionWithSegments) -> String,
    formatPlainText: (SessionWithSegments) -> String,
    onDeleteSession: (Long) -> Unit,
    onClearAll: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var query by remember { mutableStateOf("") }

    val filteredSessions = remember(sessions, query) {
        if (query.isBlank()) {
            sessions
        } else {
            val q = query.trim().lowercase()
            sessions.filter { item ->
                item.session.title.lowercase().contains(q) ||
                    item.segments.any { seg ->
                        seg.vietnameseText.lowercase().contains(q) ||
                            seg.originalText.lowercase().contains(q)
                    }
            }
        }
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Lịch sử bản chép phụ đề",
                    style = MaterialTheme.typography.headlineMedium,
                    color = IvoryText
                )
                if (sessions.isNotEmpty()) {
                    TextButton(
                        onClick = onClearAll,
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("clear_all_history_button")
                    ) {
                        Text("Xóa tất cả", color = CoralError)
                    }
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Tìm kiếm nội dung phụ đề...") },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = SlateMuted
                    )
                },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("history_search_input")
            )

            if (filteredSessions.isEmpty()) {
                HistoryEmptyState(hasQuery = query.isNotBlank())
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(bottom = 24.dp)
                ) {
                    items(filteredSessions, key = { it.session.id }) { item ->
                        SessionHistoryCard(
                            item = item,
                            onCopy = {
                                val text = formatPlainText(item)
                                if (text.isNotBlank()) {
                                    clipboard.setText(AnnotatedString(text))
                                }
                            },
                            onShareSrt = {
                                val srt = formatSrt(item)
                                if (srt.isNotBlank()) {
                                    val sendIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "text/plain"
                                        putExtra(Intent.EXTRA_SUBJECT, "${item.session.title}.srt")
                                        putExtra(Intent.EXTRA_TEXT, srt)
                                    }
                                    context.startActivity(
                                        Intent.createChooser(sendIntent, "Chia sẻ phụ đề (.SRT)")
                                    )
                                }
                            },
                            onDelete = { onDeleteSession(item.session.id) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionHistoryCard(
    item: SessionWithSegments,
    onCopy: () -> Unit,
    onShareSrt: () -> Unit,
    onDelete: () -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    val dateFormat = remember { SimpleDateFormat("dd/MM/yyyy • HH:mm", Locale.getDefault()) }

    Card(
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurface),
        border = BorderStroke(1.dp, SlateBorder)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(color = AmberGoldSoft, shape = RoundedCornerShape(6.dp)) {
                            Text(
                                text = item.session.engineMode,
                                style = MaterialTheme.typography.labelSmall,
                                color = AmberGold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                        Text(
                            text = "${item.session.primaryLanguage} • ${item.segments.size} câu",
                            style = MaterialTheme.typography.labelSmall,
                            color = IceCyan
                        )
                    }
                    Text(
                        text = item.session.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = IvoryText
                    )
                    Text(
                        text = dateFormat.format(Date(item.session.createdAtMs)),
                        style = MaterialTheme.typography.bodySmall,
                        color = SlateMuted
                    )
                }

                Icon(
                    imageVector = if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = if (expanded) "Thu gọn" else "Mở rộng",
                    tint = SlateMuted
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    HorizontalDivider(color = SlateBorder)

                    if (item.segments.isEmpty()) {
                        Text(
                            text = "Phiên này chưa ghi nhận lời nói nào.",
                            style = MaterialTheme.typography.bodySmall,
                            color = SlateMuted
                        )
                    } else {
                        item.segments.sortedBy { it.timestampMs }.take(25).forEach { seg ->
                            Surface(
                                color = CinemaSurfaceHigh,
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp)
                                ) {
                                    if (seg.originalText.isNotBlank() &&
                                        !seg.originalText.equals(seg.vietnameseText, true)
                                    ) {
                                        Text(
                                            text = seg.originalText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = SlateMuted
                                        )
                                    }
                                    Text(
                                        text = seg.vietnameseText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = IvoryText
                                    )
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        OutlinedButton(
                            onClick = onCopy,
                            border = BorderStroke(1.dp, SlateBorder),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = IvoryText, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Sao chép", color = IvoryText)
                        }
                        OutlinedButton(
                            onClick = onShareSrt,
                            border = BorderStroke(1.dp, IceCyan.copy(alpha = 0.6f)),
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                        ) {
                            Icon(Icons.Default.Share, contentDescription = null, tint = IceCyan, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Xuất .SRT", color = IceCyan)
                        }
                        IconButton(
                            onClick = onDelete,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.DeleteOutline,
                                contentDescription = "Xóa phiên này",
                                tint = CoralError
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryEmptyState(hasQuery: Boolean) {
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = CinemaSurface),
        border = BorderStroke(1.dp, SlateBorder)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AsyncResourceImage(
                resId = R.drawable.img_cinema_wave_hero_1796785432572,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(RoundedCornerShape(14.dp))
            )
            Icon(
                imageVector = Icons.Default.History,
                contentDescription = null,
                tint = AmberGold,
                modifier = Modifier.size(32.dp)
            )
            Text(
                text = if (hasQuery) "Không tìm thấy phụ đề phù hợp" else "Chưa có lịch sử phụ đề",
                style = MaterialTheme.typography.titleMedium,
                color = IvoryText
            )
            Text(
                text = if (hasQuery) {
                    "Hãy thử từ khóa khác."
                } else {
                    "Khi bạn bật phụ đề trực tiếp ở tab Trực Tiếp, các đoạn hội thoại sẽ được lưu gọn gàng tại đây để bạn xem lại hoặc xuất file .SRT."
                },
                style = MaterialTheme.typography.bodySmall,
                color = SlateMuted,
                textAlign = TextAlign.Center
            )
        }
    }
}
