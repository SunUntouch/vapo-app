package sunny.app.sb.vapo.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import kotlinx.coroutines.delay
import sunny.app.sb.vapo.ui.theme.Spacing

/** The device states the gallery can show. */
private enum class DemoState { Off, Heating, Ready, Pump, Mix }

/** How long the pretend device of the gallery takes to confirm a toggle. */
private const val DEMO_ANSWER_MS = 1_200L

/**
 * All building blocks of the design system on one page, with a switch for the device state. Only
 * reachable in debug builds; theme, corners and font are changed on the design page.
 */
@Composable
fun ComponentGallery(onBack: () -> Unit) {
    val s = strings
    val u = LocalTempUnit.current
    var demo by rememberSaveable { mutableStateOf(DemoState.Heating) }
    var target by rememberSaveable { mutableIntStateOf(190) }
    var sort by remember { mutableStateOf(SortChoice(0, false)) }
    var filters by remember { mutableStateOf(setOf(0)) }
    var choice by rememberSaveable { mutableIntStateOf(0) }

    val heaterOn = demo == DemoState.Heating || demo == DemoState.Ready || demo == DemoState.Mix
    val pumpOn = demo == DemoState.Pump || demo == DemoState.Mix
    val ready = demo == DemoState.Ready
    val current = when (demo) {
        DemoState.Off -> 24.0
        DemoState.Ready -> target.toDouble()
        else -> 168.0
    }
    val look = dialLook(heaterOn, pumpOn, ready)
    val stateName = when (demo) {
        DemoState.Off -> s.dialHeaterOff
        DemoState.Heating -> s.dialHeating
        DemoState.Ready -> s.dialReady
        DemoState.Pump -> s.previewPump
        DemoState.Mix -> s.galleryMix
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = Spacing.screenEdge, end = Spacing.screenEdge, bottom = Spacing.screenEdge),
        verticalArrangement = Arrangement.spacedBy(Spacing.betweenCards),
    ) {
        VapoTopBar(s.galleryTitle, Modifier.bleed(Spacing.screenEdge), onBack = onBack)

        ChoiceGroup(
            listOf(
                DemoState.Off to s.off.replaceFirstChar { it.uppercase() },
                DemoState.Heating to s.galleryHeating,
                DemoState.Ready to s.galleryReady,
                DemoState.Pump to s.pumpName,
                DemoState.Mix to s.galleryBoth,
            ),
            demo,
            { demo = it },
        )
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            StatusSentence("$stateName · ${s.degrees(target.toDouble(), u)}", look.tone(ready))
        }

        VapoCard {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                TempDial(
                    current = current, target = target, min = 40, max = 230, unit = u.symbol,
                    heaterOn = heaterOn, stateLine = stateName, stateHighlighted = ready, hint = "",
                    onTarget = { target = it }, onToggleHeater = null, look = look,
                )
            }
        }
        VapoCard { TempBar(current, target, 40, 230, u.symbol, look) }

        // A pretend device: it confirms a toggle only after a moment
        var heaterDevice by remember { mutableStateOf(true) }
        var pumpDevice by remember { mutableStateOf(false) }
        val heater = rememberLiveState(heaterDevice) { delay(DEMO_ANSWER_MS); heaterDevice = it }
        val pump = rememberLiveState(pumpDevice) { delay(DEMO_ANSWER_MS); pumpDevice = it }
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
            StateToggle(
                s.heaterName, if (heater.value) s.on else s.off, heater.value, heater::set,
                VapoIcons.LocalFireDepartmentFilled, VapoTheme.status.heat, Modifier.weight(1f), pending = heater.isPending,
            )
            StateToggle(
                s.pumpName, if (pump.value) s.on else s.off, pump.value, pump::set,
                VapoIcons.Air, VapoTheme.status.air, Modifier.weight(1f), pending = pump.isPending,
            )
        }

        LabeledStepper(s.galleryTarget, target, { target = it }, 40..230, u.symbol, bigStep = 5)
        ChoiceGroup(listOf(0 to s.modeNormal, 1 to s.modeBoost, 2 to s.modeSuperBoostShort), choice, { choice = it })
        ChoiceGroup(listOf(170, 180, 185, 190, 200).map { it to "$it" }, target, { target = it })
        StartSplitButton(s.start, {}, listOf(MenuEntry(VapoIcons.Save, s.save) {}, MenuEntry(VapoIcons.Delete, s.delete) {}))

        SectionLabel(s.galleryLists)
        FilterChipRow(
            listOf(0 to s.history, 1 to s.statistics, 2 to s.widgets),
            filters,
            { filters = if (it in filters) filters - it else filters + it },
        )
        SortChipRow(listOf(0 to s.sortName, 1 to s.sortRecent, 2 to s.sortDuration), sort, { sort = it })
        ListGroup {
            entry(onClick = {}) { Text(s.history, Modifier.weight(1f)); VIcon(VapoIcons.ChevronRight) }
            entry(onClick = {}) { Text(s.statistics, Modifier.weight(1f)); VIcon(VapoIcons.ChevronRight) }
            entry { Text(s.widgets) }
        }
        VapoCard {
            ChartLegend(
                listOf(
                    LegendItem(s.legendCurrent, MaterialTheme.colorScheme.primary),
                    LegendItem(s.legendTarget, MaterialTheme.colorScheme.secondary, LegendMark.Dashed),
                    LegendItem(s.legendPump, MaterialTheme.colorScheme.tertiary, LegendMark.Area),
                    LegendItem(s.legendHeater, MaterialTheme.colorScheme.primary, LegendMark.Bar),
                ),
            )
        }
        VapoCard { EmptyState(VapoIcons.History, s.noSessions, action = StateAction(s.start) {}) }
        VapoCard { ErrorState(s.sessionsNoMatch, action = StateAction(s.back, onBack)) }

        // The status roles, for checking them against a palette
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
            listOf(StatusTone.Heat, StatusTone.Ready, StatusTone.Air, StatusTone.Mix, StatusTone.Warn, StatusTone.Neutral).forEach {
                StatusSentence(it.name.lowercase(), it, Modifier.fillMaxWidth())
            }
        }

        Box(Modifier.fillMaxWidth().padding(vertical = Spacing.s), contentAlignment = Alignment.Center) {
            EditorToolbar(canUndo = true, onUndo = {}, canRedo = false, onRedo = {}, canSave = true, onSave = {})
        }
    }
}
