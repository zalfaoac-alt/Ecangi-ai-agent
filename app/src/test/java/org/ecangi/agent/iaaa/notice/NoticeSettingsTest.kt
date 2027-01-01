package org.ecangi.agent.iaaa.notice

import org.junit.Assert.assertEquals
import org.junit.Test

class NoticeSettingsTest {
    @Test fun aTapGoesThroughTheChoicesAndAReminderIsNeverOff() {
        assertEquals(NoticeSound.SILENT, NoticeSettings.next(NoticeKind.TASKS, NoticeSound.SOUND))
        assertEquals(NoticeSound.OFF, NoticeSettings.next(NoticeKind.TASKS, NoticeSound.SILENT))
        assertEquals(NoticeSound.SOUND, NoticeSettings.next(NoticeKind.TASKS, NoticeSound.OFF))
        assertEquals(NoticeSound.SOUND, NoticeSettings.next(NoticeKind.REMINDER, NoticeSound.SILENT))
        assertEquals(listOf(NoticeSound.SOUND, NoticeSound.SILENT), NoticeSettings.choices(NoticeKind.REMINDER))
    }

    @Test fun anUnreadableChoiceMeansSound() {
        assertEquals(NoticeSound.SOUND, NoticeSettings.read(null, NoticeKind.TASKS))
        assertEquals(NoticeSound.SOUND, NoticeSettings.read("LOUD", NoticeKind.TASKS))
        assertEquals(NoticeSound.OFF, NoticeSettings.read("OFF", NoticeKind.TASKS))
        assertEquals(NoticeSound.SOUND, NoticeSettings.read("OFF", NoticeKind.REMINDER))
    }

    @Test fun thePrivacyChoicesFollowEachOtherAndComeBack() {
        assertEquals(NoticePrivacy.WORDLESS, NoticeSettings.next(NoticePrivacy.PHONE))
        assertEquals(NoticePrivacy.UNSEEN, NoticeSettings.next(NoticePrivacy.WORDLESS))
        assertEquals(NoticePrivacy.PHONE, NoticeSettings.next(NoticePrivacy.UNSEEN))
    }
}
