package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import java.util.Set;

import org.gregochr.home.music.library.EntryState;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.state.Unknown;
import org.gregochr.home.platform.web.openapi.FieldSpec;
import org.junit.jupiter.api.Test;

/**
 * Every member the API documents in {@code reported} is one the state is built from as a {@link Known} (ADR-0045), so
 * a new member cannot be added without saying whether it is known.
 */
class ReportedMembersTest {

    /** Neither says anything of a device: the list itself, and the mark of one that has gone. */
    private static final Set<String> NOT_MEMBERS = Set.of(Unknown.MEMBER, "gone");

    private static List<String> documented(String schema) {
        return MusicApiSchemas.summaries().states().stream().map(state -> state.reported())
            .filter(reported -> reported.schema().equals(schema))
            .flatMap(reported -> reported.fields().stream()).map(FieldSpec::name)
            .filter(name -> !NOT_MEMBERS.contains(name)).toList();
    }

    private static List<String> said(Class<? extends Record> members) {
        assertThat(members.getRecordComponents()).allSatisfy(component -> assertThat(raw(component))
            .as(component.getName()).isEqualTo(Known.class));
        return Arrays.stream(members.getRecordComponents()).map(RecordComponent::getName).toList();
    }

    private static Object raw(RecordComponent component) {
        return component.getGenericType() instanceof ParameterizedType type ? type.getRawType() : component.getType();
    }

    @Test
    void everyDocumentedMemberOfAnEntryIsOneItIsBuiltFrom() {
        assertThat(documented("EntryState")).containsExactlyInAnyOrderElementsOf(said(EntryState.Said.class));
    }
}
