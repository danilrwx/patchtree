package dev.inkpatch

import androidx.activity.*
import androidx.activity.compose.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.core.view.WindowCompat

@Composable
internal fun Reader.App() {
    val dark = LocalCode.current.dark
    val view = androidx.compose.ui.platform.LocalView.current
    DisposableEffect(view, keepAwake) {
        val before = view.keepScreenOn
        view.keepScreenOn = keepAwake
        onDispose { view.keepScreenOn = before }
    }
    DisposableEffect(view, dark) {
        val window = (view.context as ComponentActivity).window
        val bars = androidx.core.view.WindowCompat.getInsetsController(window, view)
        bars.isAppearanceLightStatusBars = !dark
        bars.isAppearanceLightNavigationBars = !dark
        onDispose {}
    }
    MaterialTheme(
        colorScheme =
            if (mode == 2) LocalCode.current.palette.scheme()
            else if (dark)
                darkColorScheme(
                    primary = Color.White,
                    onPrimary = Color.Black,
                    background = Color.Black,
                    surface = Color.Black,
                    onSurface = Color.White,
                )
            else
                lightColorScheme(
                    primary = Color.Black,
                    onPrimary = Color.White,
                    background = Color.White,
                    surface = Color.White,
                    onSurface = Color.Black,
                )
    ) {
        val inbox = screen == "Review requested"
        val nestedInbox =
            inbox &&
                (repo.isNotEmpty() || (tab == 1 && (projectQuery.isNotEmpty() || projectPage > 1)))
        BackHandler(stack.isNotEmpty() || nestedInbox) { back() }
        Surface(Modifier.fillMaxSize()) {
            val reading = screen == "Diff" || screen == "File"
            val hidden = LocalHiddenBars.current
            val config = LocalConfiguration.current
            val compactReader =
                landscapeMode.compact(config.screenWidthDp, config.screenHeightDp, onyx)
            val bars =
                remember(view) {
                    WindowCompat.getInsetsController(
                        (view.context as ComponentActivity).window,
                        view,
                    )
                }
            ApplyBars(bars, hidden)
            val mobileTabs =
                if (
                    reviewPage && commit == null && autoHideTabs(config.smallestScreenWidthDp, onyx)
                )
                    remember(screen, key, config.orientation) { ReviewTabScroll() }
                else null
            val camera =
                if ((reviewPage || reading) && autoHideTabs(config.smallestScreenWidthDp, onyx))
                    cameraSpace()
                else null
            val safeInsets =
                if (camera == null) WindowInsets.safeDrawing
                else
                    WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom
                    )
            Row(Modifier.fillMaxSize().imePadding()) {
                Column(
                    Modifier.weight(1f)
                        .fillMaxHeight()
                        .windowInsetsPadding(safeInsets)
                        .then(
                            if (mobileTabs != null) Modifier.nestedScroll(mobileTabs) else Modifier
                        )
                        .padding(
                            horizontal =
                                if (compactReader && (reading || reviewPage)) 0.dp else 8.dp
                        )
                ) {
                    val identity =
                        id.replace("https://", "") +
                            if ("Overview" in stack) " · " + entry.key else ""
                    if (screen == "Diff") DiffTools(camera)
                    else if (!reading) {
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = camera?.height ?: if (reviewPage) 48.dp else 56.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (stack.isNotEmpty())
                                IconButton(onClick = { back() }) {
                                    Text(if (screen == "Editor") "×" else "←", fontSize = 26.sp)
                                }
                            val title =
                                when (screen) {
                                    "Review requested" -> "Inbox"
                                    "Diff" -> review.files[fileIndex].path.substringAfterLast('/')
                                    "Aa" -> "Reading"
                                    "Editor" ->
                                        if (draft?.reply?.isNotEmpty() == true) "Reply"
                                        else "Comment"
                                    "Overview" ->
                                        if (id.startsWith("GitLab")) "Overview !" + entry.number
                                        else "Overview #" + entry.number
                                    else -> screen
                                }
                            Column(
                                (if (camera != null) Modifier.width(camera.start - 48.dp)
                                    else Modifier.weight(1f))
                                    .padding(start = 6.dp)
                            ) {
                                Text(
                                    title,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style =
                                        if (reviewPage) MaterialTheme.typography.labelLarge
                                        else MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.Bold,
                                )
                                if (reviewPage || inbox)
                                    Text(
                                        identity,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelSmall,
                                    )
                            }
                            if (camera != null) Spacer(Modifier.weight(1f))
                            if (inbox) Btn("Accounts") { if (!busy) go("Accounts") }
                            if (reviewPage) ReviewShortcuts(this)
                            if (screen != "Aa" && screen != "Editor" && screen != "Palettes")
                                AppearanceButton()
                            ReaderMenu()
                        }
                    }
                    if ((!reading && !reviewPage) || busy) RequestDivider(busy)
                    if (
                        id != "" &&
                            !inbox &&
                            screen != "Accounts" &&
                            !reading &&
                            !reviewPage &&
                            screen != "Palettes"
                    )
                        Text(
                            identity,
                            Modifier.padding(start = 8.dp, top = 6.dp, bottom = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                        )
                    if (commit == null && reviewPage) ReviewTabs(mobileTabs)
                    if (message != "") Cell(message) { message = "" }
                    key(screen) {
                        when (screen) {
                            "patchtree",
                            "Accounts" -> Login()
                            "Aa" -> Settings()
                            "Palettes" -> ThemeGallery()
                            "Review requested" -> Inbox()
                            "Overview" -> Overview()
                            "Reviewers",
                            "CI" -> ReviewTools(source as Api, screen == "CI")
                            "Files" -> Files()
                            "Diff" -> Diff(dark, mobileTabs)
                            "File" -> Full(camera)
                            "Commits" -> Commits()
                            "Thread" -> ThreadScreen(thread!!)
                            "Editor" -> Editor()
                        }
                    }
                }
            }
            if (busy)
                Box(
                    Modifier.fillMaxSize().clickable(
                        interactionSource =
                            remember {
                                androidx.compose.foundation.interaction.MutableInteractionSource()
                            },
                        indication = null,
                    ) {}
                )
        }
        pending?.let { (d, action) ->
            AlertDialog(
                onDismissRequest = { pending = null },
                title = { Text(action) },
                text = {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(id, style = MaterialTheme.typography.labelMedium)
                        Text(entry.key + " · CI " + review.ci, fontWeight = FontWeight.Bold)
                        Text(
                            "HEAD " + d.sha,
                            fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (d.reply != "") Text("Discussion · " + d.reply)
                        d.anchor?.let { Text(it.label(), fontWeight = FontWeight.SemiBold) }
                        if (d.body.isNotBlank()) {
                            HorizontalDivider()
                            Markdown(d.body, context = suggestionContext(d.anchor))
                        }
                    }
                },
                confirmButton = { ActionButton("Confirm", primary = true) { send() } },
                dismissButton = { Btn("Cancel") { pending = null } },
            )
        }
    }
}
