package org.gregochr.home.platform.core.testing;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.library.dependencies.SliceAssignment;
import com.tngtech.archunit.library.dependencies.SliceIdentifier;

/**
 * Cuts a module into one slice per package for the cycle rules. ArchUnit's {@code slices().matching("root.(*)..")}
 * leaves the classes in the root package itself out of every slice and merges nested packages into their parent, so a
 * cycle between the root package and a sub-package, or between a package and one nested in it, would go unseen. Here
 * the root package is a slice of its own and so is every package below it, however deeply nested.
 */
public final class PackageSlices {

    /** The name of the slice that holds the root package's own classes. */
    public static final String ROOT = "(root)";

    private PackageSlices() {
    }

    /**
     * Assigns each class to the slice of its own package.
     *
     * @param rootPackage the module's root package, for example {@code org.gregochr.home.hue}
     * @return the assignment: classes outside the root package are ignored
     */
    public static SliceAssignment of(String rootPackage) {
        return new SliceAssignment() {
            @Override
            public SliceIdentifier getIdentifierOf(JavaClass javaClass) {
                String packageName = javaClass.getPackageName();
                if (packageName.equals(rootPackage)) {
                    return SliceIdentifier.of(ROOT);
                }
                if (packageName.startsWith(rootPackage + ".")) {
                    return SliceIdentifier.of(packageName.substring(rootPackage.length() + 1));
                }
                return SliceIdentifier.ignore();
            }

            @Override
            public String getDescription() {
                return "each package of " + rootPackage + " on its own";
            }
        };
    }
}
