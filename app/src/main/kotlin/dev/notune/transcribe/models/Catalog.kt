package dev.notune.transcribe.models

import dev.notune.transcribe.engine.LanguageNames
import java.util.Locale

/** A model of tinyasr, with a direct link to its file. [size] is that of the download. */
data class CatalogModel(val id: String, val size: Long, val languages: List<String>) {
    val url: String get() = "https://raw.githubusercontent.com/dkaraush/tinyasr/39021c5/models/${id.removeSuffix(".tzf")}.tzf.gz"

    fun title(locale: Locale) = LanguageNames.title(languages, locale)
}

/** All models of tinyasr. [ModelImport] downloads the ones that the user chooses. */
object Catalog {
    private fun model(name: String, size: Long, codes: String) = CatalogModel("$name.tzf", size, codes.split(','))

    val models = listOf(
        model("am", 36_730_123, "am"),
        model("ar", 31_288_207, "ar,ar-EG,ar-Levantine,ar-Gulf,ar-IQ,ar-MA,ar-DZ,ar-TN,ar-LY,ar-SD,ar-YE,ar-MR"),
        model("be", 36_771_925, "be"),
        model("bg-sr-hr-bs-sl-mk", 36_792_926, "bg,sr,sr_latn,hr,bs,sl,mk"),
        model("bn", 35_834_382, "bn"),
        model("el", 35_845_004, "el"),
        model("en-es-it-pt", 32_201_841, "en,es,it,pt"),
        model("en-fa", 30_111_631, "en,fa"),
        model("en-km", 30_127_841, "en,km"),
        model("en-ru-uk", 33_400_935, "en,ru,uk"),
        model("fa", 35_815_700, "fa"),
        model("fr-de", 32_274_593, "fr,de"),
        model("gu-bn-pa-si-or-as", 38_290_793, "gu,bn,pa,si,or,as"),
        model("he", 37_799_563, "he"),
        model("hi-mr-ur", 31_845_599, "hi,hi-Deva,mr,mr-Deva,ur"),
        model("hu-fi-et", 37_774_766, "hu,fi,et"),
        model("id-ms", 31_307_751, "id,ms"),
        model("ja", 38_764_152, "ja,ja-Hira,ja-Kana"),
        model("ka-hy", 36_813_389, "ka,hy"),
        model("kk-ky", 37_766_871, "kk,ky"),
        model("ko", 37_771_646, "ko"),
        model("ku", 36_787_172, "ku-Kurmanji,ku-Sorani"),
        model("lt-lv", 36_807_639, "lt,lv"),
        model("mn", 36_715_471, "mn"),
        model("my", 35_838_550, "my"),
        model("nl-sv-no-da-is-af", 38_278_216, "nl,sv,no-Bokmål,no-Nynorsk,da,is,af"),
        model("pl-cs-sk", 31_813_790, "pl,cs,sk"),
        model("ro-sq", 36_809_390, "ro,sq"),
        model("ta-te-kn-ml", 38_749_394, "ta,te,kn,ml"),
        model("tg", 36_742_404, "tg"),
        model("th-lo", 36_804_890, "th,lo"),
        model("tk", 36_778_359, "tk"),
        model("tr-az", 31_313_514, "tr,az"),
        model("tt-ba", 37_754_690, "tt,ba"),
        model("uz", 34_192_850, "en,uz-Latn,uz-Latin-Russian,uz-Cyrl"),
        model("vi", 36_794_081, "vi"),
        model("yue", 39_728_127, "yue"),
        model("zh", 37_248_441, "zh-Hans,zh-Hant"),
    )

    val included = models.first { it.id == "en-ru-uk.tzf" }

    fun find(id: String): CatalogModel? = models.firstOrNull { it.id.equals(id, ignoreCase = true) }
}
