package org.gregochr.home.admin.view;

import java.util.Objects;

/**
 * One row of a Discovery table: a thing with a key, or something that has none.
 *
 * @param rowKind the kind: {@code rooms}, {@code favourites}, {@code scenes} and so on
 * @param rowName its name on the device, or {@code -} when the catalogue gives none (for what has no key)
 * @param rowKey the key in use, or {@code none}
 * @param rowId its hashed id, or {@code none}
 * @param rowHow how the key is held: Pinned, Derived, Unresolved or Unknown
 * @param rowTone the CSS class suffix of the pill that says it
 * @param rowWhy what that means, in words, or the empty text
 * @param rowFix what fixes an unresolved entry, or the empty text
 * @param rowHasWhy whether {@code rowWhy} is shown
 * @param rowHasFix whether {@code rowFix} is shown
 * @param rowYamlPath where the line goes, such as {@code sonos.pins.rooms}, or the empty text
 * @param rowYaml the line to copy, or the empty text
 * @param rowHasYaml whether there is a line to copy
 */
public record DiscoveryRow(String rowKind, String rowName, String rowKey, String rowId, String rowHow,
        String rowTone, String rowWhy, String rowFix, boolean rowHasWhy, boolean rowHasFix, String rowYamlPath,
        String rowYaml, boolean rowHasYaml) {

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public DiscoveryRow {
        Objects.requireNonNull(rowKind, "rowKind");
        Objects.requireNonNull(rowName, "rowName");
        Objects.requireNonNull(rowKey, "rowKey");
        Objects.requireNonNull(rowId, "rowId");
        Objects.requireNonNull(rowHow, "rowHow");
        Objects.requireNonNull(rowTone, "rowTone");
        Objects.requireNonNull(rowWhy, "rowWhy");
        Objects.requireNonNull(rowFix, "rowFix");
        Objects.requireNonNull(rowYamlPath, "rowYamlPath");
        Objects.requireNonNull(rowYaml, "rowYaml");
    }
}
