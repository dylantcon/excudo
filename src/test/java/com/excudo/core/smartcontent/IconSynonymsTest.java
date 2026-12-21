package com.excudo.core.smartcontent;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.*;

public class IconSynonymsTest {

    @Test
    public void anEverydayWordGivesTheNameTheIconSetsUse() {
        assertEquals(List.of("lock"), IconSynonyms.of("padlock"));
        assertEquals(List.of("lock"), IconSynonyms.of(" Padlock "));
        assertEquals(List.of("search"), IconSynonyms.of("magnifying glass"));
        assertEquals(List.of("package"), IconSynonyms.of("parcel"));
    }

    @Test
    public void aWordTheSetsAlreadyHaveGivesNothing() {
        assertTrue(IconSynonyms.of("lock").isEmpty());
        assertTrue(IconSynonyms.of(null).isEmpty());
    }
}
