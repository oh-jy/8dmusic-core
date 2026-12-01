package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertNotEquals

class TransferLabelsTest {
    @Test fun transferAndAnalysisLabelsAreTranslated() {
        val keys = listOf(
            "settings.transfer", "transfer.channel.wifi", "transfer.bluetooth", "transfer.qr_code",
            "transfer.send", "transfer.receive.confirm", "transfer.received", "transfer.sent",
            "transfer.qr.scan", "transfer.qr.show", "visual.wave", "visual.spectrum",
            "visual.loudness.short", "visual.phase.short"
        )
        for (language in listOf(AppLanguage.SIMPLIFIED, AppLanguage.TRADITIONAL, AppLanguage.ENGLISH)) {
            for (key in keys) assertNotEquals(key, AppLanguage.textForLanguage(language, key))
        }
    }
}
