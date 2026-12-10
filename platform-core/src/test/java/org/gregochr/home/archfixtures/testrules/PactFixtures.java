package org.gregochr.home.archfixtures.testrules;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Tags;

/**
 * Classes marked the way Pact's consumer and provider tests are, outside the analysed packages; the tests of
 * {@code TestRules} run the pact-tag rule against them to show it can fail. The marker annotations stand in for
 * Pact's own, which the rule matches by name.
 */
public final class PactFixtures {

    /** The fully-qualified name of {@link OnClass}, which the bite tests give the rule. */
    public static final String ON_CLASS = "org.gregochr.home.archfixtures.testrules.PactFixtures$OnClass";

    /** The fully-qualified name of {@link OnMethod}, which the bite tests give the rule. */
    public static final String ON_METHOD = "org.gregochr.home.archfixtures.testrules.PactFixtures$OnMethod";

    private PactFixtures() {
    }

    /** A marker that goes on a class, like Pact's {@code @Provider}. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.TYPE)
    public @interface OnClass {
    }

    /** A marker that goes on a method, like Pact's {@code @PactVerifyProvider}. */
    @Retention(RetentionPolicy.RUNTIME)
    @Target(ElementType.METHOD)
    public @interface OnMethod {
    }

    /** Marked on the class and tagged: allowed. */
    @OnClass
    @Tag("pact")
    public static class ClassTagged {
    }

    /** Marked on a method and tagged: allowed. */
    @Tag("pact")
    public static class MethodTagged {
        /** The marked method. */
        @OnMethod
        public void marked() {
        }
    }

    /** Marked on the class and not tagged. */
    @OnClass
    public static class ClassUntagged {
    }

    /** Marked on a method and not tagged. */
    public static class MethodUntagged {
        /** The marked method. */
        @OnMethod
        public void marked() {
        }
    }

    /** Marked on the class and tagged with another tag: only the {@code pact} tag counts. */
    @OnClass
    @Tag("spring")
    public static class WrongTag {
    }

    /** Marked on the class and tagged through a {@code @Tags} container: allowed. */
    @OnClass
    @Tags({@Tag("spring"), @Tag("pact")})
    public static class TagsContainer {
    }

    /** A tag that carries the pact tag itself. */
    @Retention(RetentionPolicy.RUNTIME)
    @Tag("pact")
    public @interface PactTagged {
    }

    /** Marked on the class and tagged through a meta-annotation: allowed. */
    @OnClass
    @PactTagged
    public static class MetaTagged {
    }

    /** Marked on the class, tagged only through its tagged superclass: allowed, as JUnit inherits the tag. */
    @OnClass
    public static class Inherits extends ClassTagged {
    }

    /** Marked on the class, with a {@code @Tags} container that has no pact tag: refused. */
    @OnClass
    @Tags({@Tag("spring"), @Tag("slow")})
    public static class TagsWithoutPact {
    }

    /** Not marked at all, and not tagged: not a pact test. */
    public static class Unmarked {
    }
}
