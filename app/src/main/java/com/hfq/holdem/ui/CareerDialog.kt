package com.hfq.holdem.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.hfq.holdem.R
import com.hfq.holdem.career.Achievement
import com.hfq.holdem.career.CareerStats
import com.hfq.holdem.engine.CardUtil
import com.hfq.holdem.engine.HandEvaluator
import kotlin.math.roundToInt

/** 大厅「战绩与成就」弹窗：生涯数据 + 14 枚成就徽章。 */
@Composable
fun CareerDialog(
    stats: CareerStats,
    onDismiss: () -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 440.dp)
                .fillMaxWidth(0.94f),
            shape = RoundedCornerShape(20.dp),
            color = HoldemColors.Panel,
        ) {
            Column(
                Modifier
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 15.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "\uD83C\uDFC6",
                        fontSize = 20.sp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.career_dialog_title),
                        color = HoldemColors.Gold,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(Color(0x1FFFFFFF))
                                .border(
                                    1.dp,
                                    HoldemColors.Gold.copy(alpha = 0.35f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = stringResource(R.string.common_close),
                                tint = HoldemColors.Gold.copy(alpha = 0.9f),
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }

                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(HoldemColors.PanelLight.copy(alpha = 0.75f))
                        .border(1.dp, HoldemColors.Gold.copy(alpha = 0.28f), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(HoldemColors.Gold.copy(alpha = 0.2f))
                            .border(2.dp, HoldemColors.Gold.copy(alpha = 0.7f), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("\uD83D\uDC51", fontSize = 21.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(stats.titleRes),
                            color = HoldemColors.Gold,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = stringResource(
                                R.string.career_progress,
                                stats.unlockedCount,
                                Achievement.values().size,
                            ),
                            color = HoldemColors.TextSecondary,
                            fontSize = 10.5.sp,
                        )
                        Spacer(Modifier.height(5.dp))
                        val progress = if (Achievement.values().isEmpty()) 0f else {
                            stats.unlockedCount.toFloat() / Achievement.values().size
                        }
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(Color(0x1FFFFFFF)),
                        ) {
                            if (progress > 0f) {
                                Box(
                                    Modifier
                                        .fillMaxWidth(progress.coerceIn(0f, 1f))
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(HoldemColors.Gold.copy(alpha = 0.9f)),
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                CareerSectionLabel(stringResource(R.string.career_section_stats))
                Spacer(Modifier.height(7.dp))

                val noValue = stringResource(R.string.career_stat_none)
                val bestHand = if (stats.bestHandCategory >= 0) {
                    HandEvaluator.categoryName(stats.bestHandCategory shl 20)
                } else {
                    noValue
                }
                val winRate = if (stats.handsPlayed > 0) {
                    "${(stats.winRate * 100).roundToInt()}%"
                } else {
                    noValue
                }
                CareerStatRow(
                    left = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_hands),
                            value = stats.handsPlayed.toString(),
                            detail = stringResource(stats.titleRes),
                            modifier = Modifier.weight(1f),
                        )
                    },
                    right = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_win_rate),
                            value = winRate,
                            detail = stringResource(
                                R.string.career_stat_win_detail,
                                stats.handsWon,
                                stats.handsPlayed,
                            ),
                            fraction = stats.winRate,
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                CareerStatRow(
                    left = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_streak),
                            value = stringResource(
                                R.string.career_stat_value_pair,
                                stats.currentWinStreak,
                                stats.bestWinStreak,
                            ),
                            detail = when {
                                stats.currentWinStreak >= 2 ->
                                    stringResource(R.string.career_stat_on_fire)
                                stats.bestWinStreak > 0 ->
                                    stringResource(R.string.career_stat_streak_best, stats.bestWinStreak)
                                else -> noValue
                            },
                            modifier = Modifier.weight(1f),
                        )
                    },
                    right = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_biggest_pot),
                            value = if (stats.biggestPotWon > 0) {
                                CardUtil.formatChips(stats.biggestPotWon)
                            } else {
                                noValue
                            },
                            detail = stringResource(R.string.career_stat_gross_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                CareerStatRow(
                    left = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_biggest_net),
                            value = if (stats.biggestNetWin > 0) {
                                "+${CardUtil.formatChips(stats.biggestNetWin)}"
                            } else {
                                noValue
                            },
                            detail = stringResource(R.string.career_stat_net_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                    right = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_best_hand),
                            value = bestHand,
                            detail = stringResource(R.string.career_stat_best_hand_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                CareerStatRow(
                    left = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_showdown),
                            value = stats.showdownWins.toString(),
                            detail = stringResource(R.string.career_stat_showdown_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                    right = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_fold),
                            value = stats.foldWins.toString(),
                            detail = stringResource(R.string.career_stat_fold_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                )
                Spacer(Modifier.height(8.dp))
                CareerStatRow(
                    left = {
                        CareerStatCard(
                            title = stringResource(R.string.career_stat_allin),
                            value = stats.allInWins.toString(),
                            detail = stringResource(R.string.career_stat_allin_hint),
                            modifier = Modifier.weight(1f),
                        )
                    },
                    right = {
                        CareerStatCard(
                            title = stringResource(R.string.career_section_achievements),
                            value = stringResource(
                                R.string.career_progress,
                                stats.unlockedCount,
                                Achievement.values().size,
                            ),
                            detail = stringResource(stats.titleRes),
                            fraction = if (Achievement.values().isEmpty()) 0f else {
                                stats.unlockedCount.toFloat() / Achievement.values().size
                            },
                            modifier = Modifier.weight(1f),
                        )
                    },
                )

                Spacer(Modifier.height(16.dp))
                CareerSectionLabel(stringResource(R.string.career_section_achievements))
                Spacer(Modifier.height(7.dp))
                val all = Achievement.values().toList()
                all.chunked(2).forEachIndexed { rowIndex, rowItems ->
                    if (rowIndex > 0) Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        rowItems.forEach { achievement ->
                            AchievementCard(
                                achievement = achievement,
                                unlocked = achievement.id in stats.unlocked,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (rowItems.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun CareerSectionLabel(text: String) {
    Text(
        text = text,
        color = HoldemColors.Gold,
        fontSize = 11.sp,
        letterSpacing = 1.2.sp,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
private fun CareerStatRow(
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        left()
        right()
    }
}

@Composable
private fun CareerStatCard(
    title: String,
    value: String,
    detail: String,
    modifier: Modifier = Modifier,
    fraction: Float? = null,
) {
    Column(
        modifier
            .clip(RoundedCornerShape(11.dp))
            .background(HoldemColors.PanelLight.copy(alpha = 0.6f))
            .padding(horizontal = 11.dp, vertical = 9.dp),
    ) {
        Text(
            text = title,
            color = HoldemColors.TextSecondary,
            fontSize = 9.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(2.dp))
        Text(
            text = value,
            color = HoldemColors.Gold,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (fraction != null) {
            Spacer(Modifier.height(5.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(5.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(Color(0x1FFFFFFF)),
            ) {
                if (fraction > 0f) {
                    Box(
                        Modifier
                            .fillMaxWidth(fraction.coerceIn(0f, 1f))
                            .height(5.dp)
                            .clip(RoundedCornerShape(3.dp))
                            .background(HoldemColors.Gold.copy(alpha = 0.85f)),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = detail,
            color = HoldemColors.TextSecondary.copy(alpha = 0.8f),
            fontSize = 8.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AchievementCard(
    achievement: Achievement,
    unlocked: Boolean,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    Row(
        modifier
            .clip(shape)
            .background(
                if (unlocked) HoldemColors.Gold.copy(alpha = 0.13f)
                else HoldemColors.PanelLight.copy(alpha = 0.38f),
            )
            .border(
                1.dp,
                if (unlocked) HoldemColors.Gold.copy(alpha = 0.65f) else Color(0x16FFFFFF),
                shape,
            )
            .padding(horizontal = 9.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = if (unlocked) achievement.icon else "\uD83D\uDD12",
            fontSize = 19.sp,
            modifier = if (unlocked) Modifier else Modifier.alpha(0.45f),
        )
        Spacer(Modifier.width(7.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(achievement.titleRes),
                color = if (unlocked) HoldemColors.Gold else HoldemColors.TextSecondary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(achievement.descRes),
                color = HoldemColors.TextSecondary.copy(alpha = if (unlocked) 0.85f else 0.55f),
                fontSize = 8.8.sp,
                lineHeight = 11.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
