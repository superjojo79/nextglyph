package nextglyph.engine.fuzz;

import static org.assertj.core.api.Assertions.assertThat;

import com.code_intelligence.jazzer.api.FuzzedDataProvider;
import com.code_intelligence.jazzer.junit.FuzzTest;
import nextglyph.engine.stats.KeyHeatmap;
import nextglyph.engine.stats.TypingStats;
import nextglyph.engine.training.TrainingResults;
import nextglyph.engine.training.game.DictationScores;
import nextglyph.engine.training.game.FallingScores;
import nextglyph.engine.training.game.GameRecords;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Fuzzing des états enregistrés en texte (carte de chaleur, compteurs de saisie, résultats d'entraînement, records
 * et meilleurs scores des jeux) : la lecture est tolérante, elle ne lève jamais d'exception et ce qu'elle accepte se réécrit à l'identique.
 */
class StoredStateFuzzTest {

    private static String validHeatmap() {
        return new KeyHeatmap().serialize();
    }

    private static String validCounters() {
        return new TypingStats.Counters().serialize();
    }

    private static String validTrainingResults() {
        String counts = "0,".repeat(25) + "3";
        return "t1;4;412500,250;480000,0;" + counts + ";" + counts + ";AZERTY";
    }

    private static String validGameRecords() {
        return "g1;first_race,flawless\nextreme_alphabetic;-;fr;12;1a2b3c4d;900,1200\n"
                + "normal;QWERTY;en;558035;0;400,0,650";
    }

    private static String validFallingScores() {
        return "f1;first_game,grid\nextreme_alphabetic;-;fr;slow;420\n"
                + "normal;QWERTY;en;fast;1";
    }

    private static String validDictationScores() {
        return "d1\nextreme_alphabetic;-;fr;420\n"
                + "normal;QWERTY;en;1";
    }

    @Nested
    class HappyPath {
        @Test
        @DisplayName("des meilleurs scores de dictée se relisent à l'identique")
        void dictationScoresRoundTrip() {
            assertThat(DictationScores.Companion.parse(validDictationScores()).serialize())
                    .isEqualTo(validDictationScores());
        }

        @Test
        @DisplayName("des meilleurs scores de jeu se relisent à l'identique")
        void fallingScoresRoundTrip() {
            assertThat(FallingScores.Companion.parse(validFallingScores()).serialize()).isEqualTo(validFallingScores());
        }

        @Test
        @DisplayName("des résultats d'entraînement se relisent à l'identique")
        void trainingResultsRoundTrip() {
            assertThat(TrainingResults.Companion.parse(validTrainingResults()).serialize())
                    .isEqualTo(validTrainingResults());
        }

        @Test
        @DisplayName("des records de jeu se relisent à l'identique")
        void gameRecordsRoundTrip() {
            assertThat(GameRecords.Companion.parse(validGameRecords()).serialize()).isEqualTo(validGameRecords());
        }

        @Test
        @DisplayName("une carte de chaleur vide se relit à l'identique")
        void emptyHeatmapRoundTrips() {
            assertThat(KeyHeatmap.Companion.parse(validHeatmap()).serialize()).isEqualTo(validHeatmap());
        }

        @Test
        @DisplayName("des compteurs vides se relisent à l'identique")
        void emptyCountersRoundTrip() {
            assertThat(TypingStats.Counters.Companion.parse(validCounters()).serialize()).isEqualTo(validCounters());
        }
    }

    @Nested
    class ErrorCases {
        @FuzzTest(maxDuration = "30s")
        @DisplayName("une carte de chaleur arbitraire ne lève aucune exception et se réécrit de façon stable")
        void arbitraryHeatmapNeverThrows(FuzzedDataProvider data) {
            String serialized = KeyHeatmap.Companion.parse(FuzzInputs.text(data, validHeatmap())).serialize();

            assertThat(KeyHeatmap.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }

        @FuzzTest(maxDuration = "30s")
        @DisplayName("des compteurs arbitraires ne lèvent aucune exception et se réécrivent de façon stable")
        void arbitraryCountersNeverThrow(FuzzedDataProvider data) {
            String serialized = TypingStats.Counters.Companion.parse(FuzzInputs.text(data, validCounters())).serialize();

            assertThat(TypingStats.Counters.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }

        @FuzzTest(maxDuration = "30s")
        @DisplayName("des résultats d'entraînement arbitraires ne lèvent aucune exception et se réécrivent de façon stable")
        void arbitraryTrainingResultsNeverThrow(FuzzedDataProvider data) {
            String stored = FuzzInputs.text(data, validTrainingResults());
            String serialized = TrainingResults.Companion.parse(stored).serialize();

            assertThat(TrainingResults.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }

        @FuzzTest(maxDuration = "30s")
        @DisplayName("des records de jeu arbitraires ne lèvent aucune exception et se réécrivent de façon stable")
        void arbitraryGameRecordsNeverThrow(FuzzedDataProvider data) {
            String serialized = GameRecords.Companion.parse(FuzzInputs.text(data, validGameRecords())).serialize();

            assertThat(GameRecords.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }

        @FuzzTest(maxDuration = "30s")
        @DisplayName("des meilleurs scores arbitraires ne lèvent aucune exception et se réécrivent de façon stable")
        void arbitraryFallingScoresNeverThrow(FuzzedDataProvider data) {
            String serialized = FallingScores.Companion.parse(FuzzInputs.text(data, validFallingScores())).serialize();

            assertThat(FallingScores.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }

        @FuzzTest(maxDuration = "30s")
        @DisplayName("des scores de dictée arbitraires ne lèvent aucune exception et se réécrivent de façon stable")
        void arbitraryDictationScoresNeverThrow(FuzzedDataProvider data) {
            String serialized = DictationScores.Companion.parse(FuzzInputs.text(data, validDictationScores())).serialize();

            assertThat(DictationScores.Companion.parse(serialized).serialize()).isEqualTo(serialized);
        }
    }

    @Nested
    class BoundaryValues {
        @Test
        @DisplayName("une valeur absente ou vide donne un état vide")
        void absentOrEmptyGivesEmptyState() {
            assertThat(KeyHeatmap.Companion.parse(null).serialize()).isEqualTo(validHeatmap());
            assertThat(KeyHeatmap.Companion.parse("").serialize()).isEqualTo(validHeatmap());
            assertThat(TypingStats.Counters.Companion.parse(null).serialize()).isEqualTo(validCounters());
            assertThat(TypingStats.Counters.Companion.parse("").serialize()).isEqualTo(validCounters());
        }

        @Test
        @DisplayName("un nombre hors de la plage d'un entier est ignoré sans exception")
        void hugeNumberIsIgnored() {
            String huge = "v2;" + "99999999999999999999;".repeat(15) + "0";

            assertThat(TypingStats.Counters.Companion.parse(huge).serialize()).isEqualTo(validCounters());
        }
    }
}
