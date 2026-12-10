package j5i.spatial8d.ui

import kotlin.test.Test
import kotlin.test.assertNotEquals

class TransferLabelsTest {
    @Test fun transferAndAnalysisLabelsAreTranslated() {
        val keys = listOf(
            "settings.transfer", "transfer.channel.wifi", "transfer.bluetooth", "transfer.qr_code",
            "transfer.send", "transfer.receive.confirm", "transfer.received", "transfer.sent",
            "transfer.qr.scan", "transfer.qr.show", "visual.wave", "visual.spectrum",
            "transfer.sync.action", "transfer.sync.hint", "transfer.sync.progress",
            "transfer.sync.running", "transfer.sync.lookup", "transfer.sync.done",
            "transfer.sync.equal", "transfer.sync.failed", "transfer.sync.need_target",
            "transfer.sync.wifi_only",
            "transfer.mode.sync", "transfer.sync.select", "transfer.sync.address", "transfer.sync.scan",
            "visual.loudness.short", "visual.phase.short"
        )
        for (language in listOf(AppLanguage.SIMPLIFIED, AppLanguage.TRADITIONAL, AppLanguage.ENGLISH)) {
            for (key in keys) assertNotEquals(key, AppLanguage.textForLanguage(language, key))
        }
    }
}
