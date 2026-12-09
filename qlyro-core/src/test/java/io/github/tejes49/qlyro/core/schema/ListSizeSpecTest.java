package io.github.tejes49.qlyro.core.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ListSizeSpecTest {

    @Test
    void requiresOneSlicingArgumentByDefault() {
        assertThat(new ListSizeSpec(null, List.of("first"), List.of()).requireOneSlicingArgument())
                .isTrue();
    }

    @Test
    void isImmutable() {
        List<String> slicing = new ArrayList<>(List.of("first"));
        ListSizeSpec spec = new ListSizeSpec(null, slicing, List.of());
        slicing.add("last");

        assertThat(spec.slicingArguments()).containsExactly("first");
        assertThatThrownBy(() -> spec.sizedFields().add("edges")).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void hasSizeInformationOnlyWithAssumedSizeOrSlicingArguments() {
        assertThat(new ListSizeSpec(5, List.of(), List.of()).hasSizeInformation())
                .isTrue();
        assertThat(new ListSizeSpec(null, List.of("first"), List.of()).hasSizeInformation())
                .isTrue();
        assertThat(new ListSizeSpec(null, List.of(), List.of("edges")).hasSizeInformation())
                .isFalse();
    }
}
