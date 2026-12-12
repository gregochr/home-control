package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * One service's part of the Discovery page: its table, its whole {@code pins:} block, and its households when there
 * are several.
 *
 * @param sectionId the id of the section's heading
 * @param sectionTitle the heading
 * @param sectionConfigPath the service's section of {@code config.yaml}, such as {@code sonos}
 * @param sectionRows the table's rows
 * @param sectionHasRows whether there are rows
 * @param sectionYaml the whole {@code pins:} block
 * @param sectionHasYamlNote whether some entries were left out of the block
 * @param sectionYamlNote how many, in words
 * @param sectionHasHouseholds whether there is more than one household to choose from
 * @param sectionHouseholds the households, each with its line
 */
public record DiscoverySection(String sectionId, String sectionTitle, String sectionConfigPath,
        List<DiscoveryRow> sectionRows, boolean sectionHasRows, String sectionYaml, boolean sectionHasYamlNote,
        String sectionYamlNote, boolean sectionHasHouseholds, List<HouseholdLine> sectionHouseholds) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public DiscoverySection {
        Objects.requireNonNull(sectionId, "sectionId");
        Objects.requireNonNull(sectionTitle, "sectionTitle");
        Objects.requireNonNull(sectionConfigPath, "sectionConfigPath");
        sectionRows = List.copyOf(sectionRows);
        Objects.requireNonNull(sectionYaml, "sectionYaml");
        Objects.requireNonNull(sectionYamlNote, "sectionYamlNote");
        sectionHouseholds = List.copyOf(sectionHouseholds);
    }
}
