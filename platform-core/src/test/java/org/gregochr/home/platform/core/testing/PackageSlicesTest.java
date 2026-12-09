package org.gregochr.home.platform.core.testing;

import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

class PackageSlicesTest {

    private static final String ROOT = "org.gregochr.home.platform.core";

    private static SliceIdentifier identifierOf(String rootPackage, Class<?> type) {
        JavaClass imported = new ClassFileImporter().importClass(type);
        return PackageSlices.of(rootPackage).getIdentifierOf(imported);
    }

    @Test
    void theRootPackageIsASliceOfItsOwn() {
        assertThat(identifierOf(ROOT, ResourceKey.class)).isEqualTo(SliceIdentifier.of(PackageSlices.ROOT));
    }

    @Test
    void aSubPackageIsASliceNamedAfterItsPathBelowTheRoot() {
        assertThat(identifierOf(ROOT, PackageSlices.class)).isEqualTo(SliceIdentifier.of("testing"));
    }

    @Test
    void aNestedPackageIsNotMergedIntoItsParent() {
        assertThat(identifierOf("org.gregochr.home", PackageSlices.class))
            .isEqualTo(SliceIdentifier.of("platform.core.testing"));
    }

    @Test
    void aClassOutsideTheRootPackageIsIgnored() {
        assertThat(identifierOf(ROOT, String.class)).isEqualTo(SliceIdentifier.ignore());
    }

    @Test
    void aPackageThatMerelySharesThePrefixIsIgnored() {
        assertThat(identifierOf("org.gregochr.home.platform.cor", PackageSlices.class))
            .isEqualTo(SliceIdentifier.ignore());
    }

    @Test
    void theAssignmentIsDescribed() {
        assertThat(PackageSlices.of(ROOT).getDescription()).isEqualTo("each package of " + ROOT + " on its own");
    }

    private static final String FIXTURE = "org.gregochr.home.platform.core.slicefixture.cycle";

    private static JavaClasses fixture() {
        return new ClassFileImporter().importPackages(FIXTURE);
    }

    @Test
    void theRulesSeeACycleBetweenTheRootPackageAndASubPackage() {
        String report = slices().assignedFrom(PackageSlices.of(FIXTURE)).should().beFreeOfCycles()
            .evaluate(fixture()).getFailureReport().toString();

        assertThat(report).contains("Slice (root) ->").contains("Slice sub");
    }

    @Test
    void theRulesSeeACycleBetweenAPackageAndOneNestedInIt() {
        String report = slices().assignedFrom(PackageSlices.of(FIXTURE)).should().beFreeOfCycles()
            .evaluate(fixture()).getFailureReport().toString();

        assertThat(report).contains("Slice a ->").contains("Slice a.b");
    }

    @Test
    void theMatchingFormMissesBothCycles() {
        assertThat(slices().matching(FIXTURE + ".(*)..").should().beFreeOfCycles().evaluate(fixture()).hasViolation())
            .isFalse();
    }
}
