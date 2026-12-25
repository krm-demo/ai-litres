package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class StemTest {

    @Test
    void formsOfOneWordHaveOneStem() {
        for (List<String> forms : List.of(
            List.of("крым", "крыма", "крыму", "крымом"),
            List.of("война", "войны", "войне", "войной", "войну"),
            List.of("москва", "москвы", "москве", "москвой"),
            List.of("самурай", "самураи", "самураев"),
            List.of("революция", "революции", "революцией"),
            List.of("шпион", "шпионы", "шпионов", "шпионами"))) {
            assertEquals(1, forms.stream().map(Stem::of).distinct().count(), () -> forms.stream().map(Stem::of).toList().toString());
        }
    }

    /** Examples of https://snowballstem.org/algorithms/russian/stemmer.html */
    @Test
    void stemsAreThoseOfSnowball() {
        assertEquals("вагон", Stem.of("вагонов"));
        assertEquals("важн", Stem.of("важнейшие"));
        assertEquals("валя", Stem.of("валяется"));
        assertEquals("противоестествен", Stem.of("противоестественном"));
        assertEquals("oslo", Stem.of("oslo"));
        assertEquals("в", Stem.of("в"));
    }
}
