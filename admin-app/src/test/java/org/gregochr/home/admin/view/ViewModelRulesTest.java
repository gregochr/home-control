package org.gregochr.home.admin.view;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.ArrayList;
import java.util.List;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import org.junit.jupiter.api.Test;

/**
 * JMustache throws on a null it prints, and a template cannot test for one, so no view model may hold a null: an
 * absent text is an empty text, an absent list an empty list, and an absent part a flag. This builds each record of the
 * {@code view} package with a plain value in every component and then, one component at a time, with a null, and
 * demands that the constructor refuses it.
 */
class ViewModelRulesTest {

    private static final String VIEW = "org.gregochr.home.admin.view";

    private static List<Class<?>> viewRecords() {
        List<Class<?>> records = new ArrayList<>();
        for (JavaClass type : new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
                .importPackages(VIEW)) {
            if (type.isRecord() && !type.getModifiers().contains(JavaModifier.PRIVATE)) {
                records.add(type.reflect());
            }
        }
        return records;
    }

    private static Object plain(Class<?> type) throws ReflectiveOperationException {
        if (type == String.class) {
            return "x";
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 1;
        }
        if (type == List.class) {
            return List.of();
        }
        if (type.isRecord()) {
            return build(type, -1);
        }
        throw new AssertionError("add a plain value for " + type);
    }

    private static Object build(Class<?> record, int nullAt) throws ReflectiveOperationException {
        RecordComponent[] components = record.getRecordComponents();
        Object[] values = new Object[components.length];
        Class<?>[] types = new Class<?>[components.length];
        for (int i = 0; i < components.length; i++) {
            types[i] = components[i].getType();
            values[i] = i == nullAt ? null : plain(types[i]);
        }
        var constructor = record.getDeclaredConstructor(types);
        constructor.setAccessible(true);
        return constructor.newInstance(values);
    }

    @Test
    void theViewPackageHasTheRecordsTheTemplatesRender() {
        assertThat(viewRecords()).extracting(Class::getSimpleName).contains("DevicesPage", "Frame", "Nav",
            "Dot", "Stat", "Banner", "RoomCard", "HueCard");
    }

    @Test
    void everyRecordBuildsFromPlainValues() throws ReflectiveOperationException {
        for (Class<?> record : viewRecords()) {
            assertThat(build(record, -1)).as(record.getSimpleName()).isNotNull();
        }
    }

    @Test
    void noRecordAcceptsANullComponent() throws ReflectiveOperationException {
        int checked = 0;
        for (Class<?> record : viewRecords()) {
            RecordComponent[] components = record.getRecordComponents();
            for (int i = 0; i < components.length; i++) {
                if (components[i].getType().isPrimitive()) {
                    continue;
                }
                int at = i;
                String what = record.getSimpleName() + "." + components[i].getName();
                assertThatThrownBy(() -> build(record, at)).as(what).isInstanceOf(InvocationTargetException.class)
                    .hasCauseInstanceOf(NullPointerException.class);
                checked++;
            }
        }
        assertThat(checked).as("every reference component of every record was tried").isGreaterThan(30);
    }
}
