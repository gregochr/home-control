package org.gregochr.home.platform.core.codec;

import java.math.BigDecimal;

import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * Writes a {@link BigDecimal} as a plain JSON number: never in exponent form ({@code 6E+1}, {@code 1E-7}), and with
 * the scale it has ({@code 60.00} stays {@code 60.00}). It is attached to the ramp's values, so the wire does not
 * depend on how a particular mapper is configured, in the codec or in Spring MVC.
 */
public final class PlainDecimalSerializer extends StdSerializer<BigDecimal> {

    /** Creates the serializer; Jackson calls this when it meets {@code @JsonSerialize(using = ...)}. */
    public PlainDecimalSerializer() {
        super(BigDecimal.class);
    }

    @Override
    public void serialize(BigDecimal value, JsonGenerator generator, SerializationContext context) {
        generator.writeNumber(value.toPlainString());
    }
}
