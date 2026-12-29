package dev.netrunners.visionone.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class ScriptTest {
    @Test
    fun cyrillicToLatin() {
        assertEquals("Ljubav, Njegoš i DŽEP: đak žuri.", "Љубав, Његош и ЏЕП: ђак жури.".toLatin())
        assertEquals("LJUBAV", "ЉУБАВ".toLatin())
        assertEquals("Hello, Žao 5 🙂", "Hello, Žao 5 🙂".toLatin())
    }

    @Test
    fun latinToCyrillic() {
        assertEquals("Љубав, Његош и ЏЕП: ђак жури.", "Ljubav, Njegoš i DŽEP: đak žuri.".toCyrillic())
        assertEquals("Чаша", "C\u030Caša".toCyrillic())
        val sentence = "Драго ми је што смо се упознали. Ђак Никола Ранђеловић."
        assertEquals(sentence, sentence.toLatin().toCyrillic())
    }

    @Test
    fun foreignNamesStayLatinForTheTranslator() {
        assertEquals("Ко пева песму Blinding Lights?", "Ko peva pesmu Blinding Lights?".forTranslation())
        assertEquals("Ко је The Weeknd? Где Taylor Swift живи?", "Ko je The Weeknd? Gde Taylor Swift živi?".forTranslation())
        assertEquals("The Weeknd је певач. Најјефтинији WhatsApp?", "The Weeknd je pevač. Najjeftiniji WhatsApp?".forTranslation())
        assertEquals("Никола Ранђеловић живи у Новом Саду. Зоолошки врт?", "Nikola Ranđelović živi u Novom Sadu. Zoološki vrt?".forTranslation())
        assertEquals("Ко је написао На Дрини ћуприју?", "Ko je napisao Na Drini ćupriju?".forTranslation())
        assertEquals("Већ је ћирилица.", "Већ је ћирилица.".forTranslation())
    }

    /** The left sides came from the real translator. */
    @Test
    fun namesGetTheirSpellingBack() {
        fun check(expected: String, translated: String, english: String) = assertEquals(expected, translated.withNamesFrom(english).toLatin())
        check("The Weeknd peva pesmu Blinding Lights.", "Тхе Веекнд пева песму Блиндинг Лигхтс.", "The Weeknd sings the song Blinding Lights.")
        check("Weekndov album After Hours bio je uspešan.", "Веекндов албум Афтер Хоурс био је успешан.", "The Weeknd's album After Hours was a success.")
        check("The Weeknd je objavio Starboy 2016. i Dawn FM 2022.", "Тхе Веекнд је објавио Старбои 2016. и Давн ФМ 2022.", "The Weeknd released Starboy in 2016 and Dawn FM in 2022.")
        check("WhatsApp su napravili Jan Koum i Brian Acton.", "ВхатсАпп су направили Јан Коум и Бриан Ацтон.", "WhatsApp was made by Jan Koum and Brian Acton.")
        check("YouTube pripada Google-u.", "ИоуТубе припада Гоогле-у.", "YouTube belongs to Google.")
        check("Hari Poter je napisao J. K. Rowling.", "Хари Потер је написао Ј. К. Ровлинг.", "Harry Potter was written by J. K. Rowling.")
        check("Tokio je glavni grad Japana, a Vašington Sjedinjenih Država.", "Токио је главни град Јапана, а Вашингтон Сједињених Држава.", "Tokyo is the capital of Japan, and Washington that of the United States.")
        check("Bi li mi pomogao?", "Би ли ми помогао?", "By the way, would you help me?")
    }
}
