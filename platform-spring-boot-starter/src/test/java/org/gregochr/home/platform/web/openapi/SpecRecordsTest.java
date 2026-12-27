package org.gregochr.home.platform.web.openapi;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.web.openapi.ObjectSpec.Alternative;
import org.junit.jupiter.api.Test;

/** The plain descriptions a service gives of its API: what they refuse, and what their refinements change. */
class SpecRecordsTest {

    private static final FieldSpec.Limits NO_LIMITS = FieldSpec.Limits.NONE;

    @Test
    void aFieldStartsOptionalAndUnboundedAndEachRefinementChangesOnlyItsOwnPart() {
        FieldSpec field = FieldSpec.integer("n");
        assertThat(field.presence()).isEqualTo(FieldSpec.Presence.OPTIONAL);
        assertThat(field.limits()).isEqualTo(NO_LIMITS);
        assertThat(field.required().presence()).isEqualTo(FieldSpec.Presence.REQUIRED);
        assertThat(field.nullable().presence()).isEqualTo(FieldSpec.Presence.NULLABLE);
        assertThat(field.describe("What").description()).isEqualTo("What");
        assertThat(field.oneOf("a", "b").values()).containsExactly("a", "b");

        FieldSpec ranged = field.range(1, 5);
        assertThat(ranged.limits().minimum()).isEqualByComparingTo(BigDecimal.ONE);
        assertThat(ranged.limits().maximum()).isEqualByComparingTo(BigDecimal.valueOf(5));
        assertThat(ranged.limits().exclusiveMinimum()).isFalse();
        FieldSpec above = field.above(0, 100);
        assertThat(above.limits().exclusiveMinimum()).isTrue();
        assertThat(above.limits().minimum()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void theCountLimitsAreKeptBesideTheRangeAndTheRangeBesideTheCounts() {
        FieldSpec field = FieldSpec.strings("rooms").maxItems(32).maxLength(10).minLength(3).range(1, 2);
        assertThat(field.limits().minLength()).isEqualTo(3);
        assertThat(field.above(0, 9).limits().minLength()).isEqualTo(3);
        assertThat(field.maxItems(33).limits().minLength()).isEqualTo(3);
        assertThat(field.maxLength(11).limits().minLength()).isEqualTo(3);
        assertThat(field.minLength(4).limits().maxLength()).isEqualTo(10);
        assertThat(field.minLength(4).limits().maxItems()).isEqualTo(32);
        assertThat(field.limits().maxItems()).isEqualTo(32);
        assertThat(field.limits().maxLength()).isEqualTo(10);
        assertThat(field.limits().maximum()).isEqualByComparingTo(BigDecimal.valueOf(2));
        assertThat(field.maxLength(11).limits().maxItems()).isEqualTo(32);
        assertThat(field.maxItems(33).limits().maxLength()).isEqualTo(10);
        assertThat(field.above(0, 9).limits().maxItems()).isEqualTo(32);
        assertThat(field.above(0, 9).limits().maxLength()).isEqualTo(10);
    }

    @Test
    void everyFactoryMakesItsKind() {
        assertThat(FieldSpec.string("a").kind()).isEqualTo(FieldSpec.Kind.STRING);
        assertThat(FieldSpec.integer("a").kind()).isEqualTo(FieldSpec.Kind.INTEGER);
        assertThat(FieldSpec.number("a").kind()).isEqualTo(FieldSpec.Kind.NUMBER);
        assertThat(FieldSpec.bool("a").kind()).isEqualTo(FieldSpec.Kind.BOOLEAN);
        assertThat(FieldSpec.strings("a").kind()).isEqualTo(FieldSpec.Kind.STRING_ARRAY);
        assertThat(FieldSpec.dateTime("a").kind()).isEqualTo(FieldSpec.Kind.DATE_TIME);
        ObjectSpec inner = ObjectSpec.of("Inner");
        assertThat(FieldSpec.object("a", inner).kind()).isEqualTo(FieldSpec.Kind.OBJECT);
        assertThat(FieldSpec.object("a", inner).object()).isSameAs(inner);
        assertThat(FieldSpec.objects("a", inner).kind()).isEqualTo(FieldSpec.Kind.OBJECT_ARRAY);
        assertThat(FieldSpec.objects("a", inner).object()).isSameAs(inner);
    }

    @Test
    void aFieldWithAnEmptyRangeANegativeCountABlankNameOrAMisplacedSchemaIsRefused() {
        FieldSpec field = FieldSpec.integer("n");
        assertThatIllegalArgumentException().isThrownBy(() -> field.range(5, 4));
        assertThatIllegalArgumentException().isThrownBy(() -> field.above(5, 4));
        assertThatIllegalArgumentException().isThrownBy(() -> field.maxItems(-1));
        assertThatIllegalArgumentException().isThrownBy(() -> field.maxLength(-1));
        assertThatIllegalArgumentException().isThrownBy(() -> field.minLength(-1));
        assertThatIllegalArgumentException().isThrownBy(() -> FieldSpec.string(" "));
        assertThatIllegalArgumentException().isThrownBy(() -> new FieldSpec("a", FieldSpec.Kind.STRING,
            FieldSpec.Presence.OPTIONAL, NO_LIMITS, List.of(), ObjectSpec.of("X"), ""));
        assertThatCode(() -> field.range(5, 5).maxItems(0).maxLength(0)).doesNotThrowAnyException();
    }

    @Test
    void aFieldWithAMissingPartIsRefused() {
        ObjectSpec inner = ObjectSpec.of("Inner");
        assertThatNullPointerException().isThrownBy(() -> FieldSpec.string(null));
        assertThatNullPointerException().isThrownBy(() -> new FieldSpec("a", null, FieldSpec.Presence.OPTIONAL,
            NO_LIMITS, List.of(), null, ""));
        assertThatNullPointerException().isThrownBy(() -> new FieldSpec("a", FieldSpec.Kind.STRING, null,
            NO_LIMITS, List.of(), null, ""));
        assertThatNullPointerException().isThrownBy(() -> new FieldSpec("a", FieldSpec.Kind.STRING,
            FieldSpec.Presence.OPTIONAL, null, List.of(), null, ""));
        assertThatNullPointerException().isThrownBy(() -> new FieldSpec("a", FieldSpec.Kind.STRING,
            FieldSpec.Presence.OPTIONAL, NO_LIMITS, null, null, ""));
        assertThatNullPointerException().isThrownBy(() -> new FieldSpec("a", FieldSpec.Kind.STRING,
            FieldSpec.Presence.OPTIONAL, NO_LIMITS, List.of(), null, null));
        assertThatNullPointerException().isThrownBy(() -> FieldSpec.object("a", null));
        assertThatNullPointerException().isThrownBy(() -> FieldSpec.objects("a", null));
        assertThat(FieldSpec.object("a", inner).describe("x").object()).isSameAs(inner);
    }

    @Test
    void anObjectKeepsItsFieldsInOrderAndCopiesThem() {
        List<FieldSpec> fields = new ArrayList<>(List.of(FieldSpec.bool("b"), FieldSpec.bool("a")));
        ObjectSpec spec = new ObjectSpec("S", "", fields, Map.of(), ObjectSpec.Alternatives.NONE, List.of());
        fields.clear();
        assertThat(spec.fields()).extracting(FieldSpec::name).containsExactly("b", "a");
    }

    @Test
    void anObjectWithABlankSchemaTwoFieldsOfOneNameOrAnAlternativeNamingAStrangerIsRefused() {
        assertThatIllegalArgumentException().isThrownBy(() -> ObjectSpec.of(" "));
        assertThatIllegalArgumentException().isThrownBy(() -> ObjectSpec.of("S", FieldSpec.bool("a"),
            FieldSpec.string("a")));
        ObjectSpec spec = ObjectSpec.of("S", FieldSpec.bool("a"));
        assertThatIllegalArgumentException().isThrownBy(() -> spec.atLeastOneOf(List.of(Alternative.having("a", "z"))));
        assertThatIllegalArgumentException().isThrownBy(() -> spec.exactlyOneOf(
            List.of(Alternative.having("a").without("z"))));
        assertThatNullPointerException().isThrownBy(() -> ObjectSpec.of(null));
        assertThatNullPointerException().isThrownBy(() -> new ObjectSpec("S", null, List.of(), Map.of(),
            ObjectSpec.Alternatives.NONE, List.of()));
        assertThatNullPointerException().isThrownBy(() -> new ObjectSpec("S", "", List.of(), Map.of(), null,
            List.of()));
        assertThatIllegalArgumentException().isThrownBy(() -> spec.refusing(List.of(
            Alternative.having("a").where("z", 1))));
    }

    @Test
    void anObjectsRefinementsChangeOnlyTheirOwnPart() {
        ObjectSpec spec = ObjectSpec.of("S", FieldSpec.bool("a"), FieldSpec.bool("b")).describe("Words")
            .example(Map.of("a", true));
        assertThat(spec.description()).isEqualTo("Words");
        assertThat(spec.example()).isEqualTo(Map.of("a", true));
        ObjectSpec any = spec.atLeastOneOf(List.of(Alternative.having("a"), Alternative.having("b")));
        assertThat(any.alternatives().exactlyOne()).isFalse();
        assertThat(any.alternatives().isNone()).isFalse();
        assertThat(any.description()).isEqualTo("Words");
        assertThat(any.example()).isEqualTo(Map.of("a", true));
        ObjectSpec one = any.exactlyOneOf(List.of(Alternative.having("a", "b")));
        assertThat(one.alternatives().exactlyOne()).isTrue();
        assertThat(one.alternatives().sets()).containsExactly(Alternative.having("a", "b"));
        assertThat(one.describe("More").alternatives()).isEqualTo(one.alternatives());
        assertThat(one.example(Map.of()).alternatives()).isEqualTo(one.alternatives());
        assertThat(ObjectSpec.Alternatives.NONE.isNone()).isTrue();
        Alternative both = Alternative.having("a").without("b").where("b", 1);
        assertThat(both.required()).containsExactly("a");
        assertThat(both.absent()).containsExactly("b");
        assertThat(both.equal()).containsEntry("b", 1);
        assertThat(one.refusing(List.of(both)).refused()).containsExactly(both);
        assertThat(one.refusing(List.of(both)).describe("x").refused()).containsExactly(both);
    }

    @Test
    void aBodyNeedsAnObjectAndSaysWhetherItIsRequired() {
        ObjectSpec spec = ObjectSpec.of("S");
        assertThat(BodySpec.required(spec).required()).isTrue();
        assertThat(BodySpec.optional(spec).required()).isFalse();
        assertThat(BodySpec.optional(spec).object()).isSameAs(spec);
        assertThatNullPointerException().isThrownBy(() -> BodySpec.required(null));
    }

    @Test
    void aStateHasReportedAndMaybeDesired() {
        ObjectSpec reported = ObjectSpec.of("R");
        ObjectSpec desired = ObjectSpec.of("D");
        assertThat(StateSpec.reportedOnly(reported).desired()).isEmpty();
        assertThat(StateSpec.of(reported, desired).desired()).containsSame(desired);
        assertThat(StateSpec.of(reported, desired).reported()).isSameAs(reported);
        assertThatNullPointerException().isThrownBy(() -> new StateSpec(null, Optional.empty()));
        assertThatNullPointerException().isThrownBy(() -> new StateSpec(reported, null));
    }

    @Test
    void theSummariesCopyTheirStatesAndBodiesAndLookABodyUpByMethodAndPath() {
        List<StateSpec> states = new ArrayList<>(List.of(StateSpec.reportedOnly(ObjectSpec.of("R"))));
        BodySpec body = BodySpec.optional(ObjectSpec.of("B"));
        ApiSummaries summaries = new ApiSummaries(Map.of(), Map.of("PUT /x", body), states);
        states.clear();
        assertThat(summaries.states()).hasSize(1);
        assertThat(summaries.bodyOf("PUT", "/x")).containsSame(body);
        assertThat(summaries.bodyOf("POST", "/x")).isEmpty();
        assertThat(new ApiSummaries(Map.of("GET /a", "A")).states()).isEmpty();
        assertThat(new ApiSummaries(Map.of("GET /a", "A")).bodies()).isEmpty();
        assertThat(ApiSummaries.NONE.states()).isEmpty();
    }
}
