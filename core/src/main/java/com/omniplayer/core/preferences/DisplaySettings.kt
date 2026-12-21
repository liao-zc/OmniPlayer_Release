package com.omniplayer.core
import android.content.Context
import android.graphics.Typeface
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File

object DisplaySettings {
    fun backgroundColor(argb: Long) = androidx.compose.ui.graphics.Color(argb.toInt())
    fun cardColor(background: androidx.compose.ui.graphics.Color) = mixWithWhite(background, 0.72f)
    fun cardVariantColor(background: androidx.compose.ui.graphics.Color) = mixWithWhite(background, 0.42f)
    fun primaryColor(background: androidx.compose.ui.graphics.Color, brand: androidx.compose.ui.graphics.Color) =
        mixColors(brand, background, 0.035f)
    fun actionColor(background: androidx.compose.ui.graphics.Color) = mixColors(
        background,
        androidx.compose.ui.graphics.Color(0xFFDCEFEB),
        0.56f
    )
    fun secondaryActionColor(background: androidx.compose.ui.graphics.Color) = mixColors(
        background,
        androidx.compose.ui.graphics.Color(0xFFE8F4F2),
        0.48f
    )
    private fun mixColors(
        base: androidx.compose.ui.graphics.Color,
        tint: androidx.compose.ui.graphics.Color,
        tintFraction: Float
    ) = androidx.compose.ui.graphics.Color(
        red = base.red * (1f - tintFraction) + tint.red * tintFraction,
        green = base.green * (1f - tintFraction) + tint.green * tintFraction,
        blue = base.blue * (1f - tintFraction) + tint.blue * tintFraction,
        alpha = base.alpha * (1f - tintFraction) + tint.alpha * tintFraction
    )
    private fun mixWithWhite(color: androidx.compose.ui.graphics.Color, whiteFraction: Float) =
        androidx.compose.ui.graphics.Color(
            red = color.red + (1f - color.red) * whiteFraction,
            green = color.green + (1f - color.green) * whiteFraction,
            blue = color.blue + (1f - color.blue) * whiteFraction,
            alpha = color.alpha + (1f - color.alpha) * whiteFraction
        )
    val backgroundChoices = linkedMapOf(
        "雾蓝" to 0xFFDCEBFA,
        "暖白" to 0xFFFFEFD1,
        "浅绿" to 0xFFDDF1DF,
        "浅灰" to 0xFFE5E8EE,
        "淡紫" to 0xFFEBDDF7
    )
    private val faces=android.util.LruCache<String,Typeface>(4)
    fun scale(c: Context) = SettingsStore.prefs(c).getFloat("font-scale", 1f).coerceIn(.75f, 1.75f)
    fun face(c: Context): String {
        val defaultFace = runCatching {
            com.omniplayer.core.config.FeatureConfigStore.readObject(c, "settings/catalog.json")
                .optJSONObject("globalDefaults")?.optString("fontFace", "黑体") ?: "黑体"
        }.getOrDefault("黑体")
        return SettingsStore.prefs(c).getString("font-face", defaultFace) ?: defaultFace
    }
    fun background(c: Context) = backgroundColor(
        backgroundChoices[SettingsStore.prefs(c).getString("background-preset", "雾蓝")] ?: backgroundChoices.getValue("雾蓝")
    )
    private fun file(c: Context, face: String): File? {
        if (face == "自定义") return File(c.filesDir, "custom-font.ttf").takeIf { it.exists() }
        val asset = when (face) { "楷体" -> "Kai.ttf"; "宋体" -> "Song.ttf"; else -> return null }
        return File(c.filesDir, asset).also { if (!it.exists()) c.assets.open("fonts/$asset").use { input -> it.outputStream().use { out -> input.copyTo(out) } } }
    }
    fun family(c: Context, face: String): FontFamily = runCatching { file(c, face)?.let { FontFamily(Font(it)) } ?: FontFamily.SansSerif }.getOrDefault(FontFamily.SansSerif)
    fun typeface(c: Context): Typeface = runCatching {
        val f=file(c,face(c)) ?: return@runCatching Typeface.DEFAULT
        val key=f.absolutePath+":"+f.lastModified()
        faces.get(key) ?: Typeface.createFromFile(f).also { faces.put(key,it) }
    }.getOrDefault(Typeface.DEFAULT)
}

@Composable
fun AppTheme(
    colorScheme: ColorScheme = lightColorScheme(primary = androidx.compose.ui.graphics.Color(0xFF087F79), background = androidx.compose.ui.graphics.Color(0xFFF3F8FA)),
    harmonizeBrandColors: Boolean = true,
    content: @Composable () -> Unit
) {
    val c = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val prefs = SettingsStore.prefs(c)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key -> if (key == "font-scale" || key == "font-face" || key == "background-preset") revision++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val typography = remember(revision) {
        val scale = DisplaySettings.scale(c); val family = DisplaySettings.family(c, DisplaySettings.face(c))
        fun TextStyle.adjust() = copy(fontFamily = family, fontSize = fontSize * scale, lineHeight = lineHeight * scale)
        val t = Typography()
        t.copy(displayLarge=t.displayLarge.adjust(), displayMedium=t.displayMedium.adjust(), displaySmall=t.displaySmall.adjust(),
            headlineLarge=t.headlineLarge.adjust(),headlineMedium=t.headlineMedium.adjust(),headlineSmall=t.headlineSmall.adjust(),
            titleLarge=t.titleLarge.adjust(),titleMedium=t.titleMedium.adjust(),titleSmall=t.titleSmall.adjust(),
            bodyLarge=t.bodyLarge.adjust(),bodyMedium=t.bodyMedium.adjust(),bodySmall=t.bodySmall.adjust(),
            labelLarge=t.labelLarge.adjust(),labelMedium=t.labelMedium.adjust(),labelSmall=t.labelSmall.adjust())
    }
    val background = DisplaySettings.background(c)
    val cardSurface = DisplaySettings.cardColor(background)
    val cardVariant = DisplaySettings.cardVariantColor(background)
    val actionContainer = DisplaySettings.actionColor(background)
    val secondaryActionContainer = DisplaySettings.secondaryActionColor(background)
    val themedColorScheme = if (harmonizeBrandColors) {
        colorScheme.copy(
            primary = DisplaySettings.primaryColor(background, colorScheme.primary),
            background = background,
            surface = cardSurface,
            surfaceTint = cardSurface,
            surfaceContainerLowest = cardSurface,
            surfaceContainerLow = cardSurface,
            surfaceContainer = cardSurface,
            surfaceContainerHigh = cardSurface,
            surfaceContainerHighest = cardSurface,
            primaryContainer = actionContainer,
            onPrimaryContainer = androidx.compose.ui.graphics.Color(0xFF075D58),
            secondaryContainer = secondaryActionContainer,
            onSecondaryContainer = androidx.compose.ui.graphics.Color(0xFF183B38),
            surfaceVariant = cardVariant,
            onSurfaceVariant = androidx.compose.ui.graphics.Color(0xFF59636D),
            outline = androidx.compose.ui.graphics.Color(0xFF87939A),
            outlineVariant = androidx.compose.ui.graphics.Color(0xFFD9E1E1)
        )
    } else {
        colorScheme.copy(
            background = background,
            surface = cardSurface,
            surfaceTint = cardSurface,
            surfaceContainerLowest = cardSurface,
            surfaceContainerLow = cardSurface,
            surfaceContainer = cardSurface,
            surfaceContainerHigh = cardSurface,
            surfaceContainerHighest = cardSurface,
            surfaceVariant = cardVariant
        )
    }
    MaterialTheme(colorScheme=themedColorScheme, typography=typography, content=content)
}

@Composable
fun BackgroundSettings() {
    val c=LocalContext.current
    val prefs=SettingsStore.prefs(c)
    var selected by remember { mutableStateOf(prefs.getString("background-preset", "雾蓝") ?: "雾蓝") }
    Text("软件背景颜色", style=MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.spacedBy(4.dp)) {
        DisplaySettings.backgroundChoices.forEach { (name, value) ->
            FilterChip(selected=selected==name, onClick={selected=name;prefs.edit().putString("background-preset",name).apply()}, label={Text(name)}, leadingIcon={
                androidx.compose.foundation.Canvas(Modifier.size(18.dp)) {
                    drawCircle(DisplaySettings.backgroundColor(value))
                    drawCircle(androidx.compose.ui.graphics.Color(0xFF667085), style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.dp.toPx()))
                }
            })
        }
    }
}

@Composable
fun FontSettings(onImport: () -> Unit, importedFace: String? = null) {
    val c=LocalContext.current; val prefs=SettingsStore.prefs(c)
    var scale by remember { mutableFloatStateOf(DisplaySettings.scale(c)) }
    var face by remember { mutableStateOf(DisplaySettings.face(c)) }
    var showImportPrompt by remember { mutableStateOf(false) }
    LaunchedEffect(importedFace) { if (importedFace != null) face = importedFace }
    Text("显示与字体",style=MaterialTheme.typography.titleMedium)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
        listOf("小" to .85f,"标准" to 1f,"大" to 1.15f,"超大" to 1.3f).forEach { (name,value) ->
            TextButton(onClick={ scale=value; prefs.edit().putFloat("font-scale",scale).apply() }) { Text(if (scale==value) "✓ $name" else name) }
        }
    }
    Text("自定义字号：${(scale*100).toInt()}%")
    Slider(value=scale,onValueChange={ scale=it; prefs.edit().putFloat("font-scale",it).apply() },valueRange=.75f..1.75f)
    Row { listOf("黑体","宋体","楷体").forEach { name -> TextButton(onClick={face=name; prefs.edit().putString("font-face",name).apply()}) { Text(if(face==name) "✓ $name" else name) } } }
    OutlinedButton(onClick={showImportPrompt=true}) { Text("导入自定义字体（TTF / OTF）") }
    if (showImportPrompt) AlertDialog(
        onDismissRequest={showImportPrompt=false},
        title={Text("选择字体文件")},
        text={Text("将在应用内浏览文件夹。每层都有返回按钮，也可取消并回到通用设置。")},
        confirmButton={TextButton(onClick={showImportPrompt=false;onImport()}) { Text("选择文件") }},
        dismissButton={TextButton(onClick={showImportPrompt=false}) { Text("取消并返回") }}
    )
    Text("字体预览：磁力播放器 123 ABC", style=MaterialTheme.typography.bodyLarge)
    Text("设置立即生效。黑体采用系统字体，宋体采用思源宋体，楷体采用霞鹜文楷。",style=MaterialTheme.typography.bodySmall)
}
