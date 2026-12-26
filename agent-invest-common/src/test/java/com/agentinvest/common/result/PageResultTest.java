package com.agentinvest.common.result;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class PageResultTest {

    @Test
    void shouldSnapshotInputList() {
        List<String> source = new ArrayList<>(List.of("first"));

        PageResult<String> result = PageResult.of(1, 10, 1, source);
        source.add("second");

        assertEquals(List.of("first"), result.getList());
    }

    @Test
    void shouldSnapshotListAssignedThroughSetter() {
        List<String> source = new ArrayList<>(List.of("first"));
        PageResult<String> result = new PageResult<>();

        result.setList(source);
        source.add("second");

        assertEquals(List.of("first"), result.getList());
    }

    @Test
    void shouldExposeAnUnmodifiableResultList() {
        PageResult<String> result = PageResult.of(1, 10, 1, List.of("first"));

        assertThrows(UnsupportedOperationException.class, () -> result.getList().add("second"));
    }
}
