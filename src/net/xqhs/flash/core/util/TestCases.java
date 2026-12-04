package net.xqhs.flash.core.util;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Container for repeated {@link TestCase} annotations. It is used automatically by Java and does not need to be
 * written explicitly.
 *
 * @author Miruna Gavrilescu
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface TestCases {
    /**
     * @return the {@link TestCase} annotations on the method.
     */
    TestCase[] value();
}