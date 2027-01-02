package app.phonedive

import org.junit.Assert.assertEquals
import org.junit.Test

class TamilConfirmationTest {
    @Test fun recognizesTamilAffirmatives() {
        listOf("ஆமா", "ஆமாம்", "ஆம்", "சரி", "சரிங்க", "அனுப்பு", "அனுப்பிடு").forEach {
            assertEquals("Expected approval for: $it", true, Words.strictSpokenConfirm(it))
        }
    }

    @Test fun recognizesTanglishAffirmatives() {
        listOf("aama", "aamam", "ama", "seri", "sari", "anupu", "anuppu", "anupidu",
            "send pannu", "send pannidu").forEach {
            assertEquals("Expected approval for: $it", true, Words.strictSpokenConfirm(it))
        }
    }

    @Test fun negativeAlwaysWins() {
        listOf("வேண்டாம்", "வேணாம்", "இல்லை", "அனுப்பாதே", "vendam", "illa", "cancel pannidu").forEach {
            assertEquals("Expected denial for: $it", false, Words.strictSpokenConfirm(it))
        }
    }

    @Test fun unrelatedSpeechDoesNotApprove() {
        listOf("என்ன செய்கிறாய்", "maybe later", "message correct ah").forEach {
            assertEquals("Expected no decision for: $it", null, Words.strictSpokenConfirm(it))
        }
    }
}
