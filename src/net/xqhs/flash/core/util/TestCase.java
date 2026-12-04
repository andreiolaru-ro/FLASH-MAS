package net.xqhs.flash.core.util;

import java.lang.annotation.ElementType;
import java.lang.annotation.Repeatable;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a method of a {@link ManualTest} as a test case. The annotation can be used several times on the same method,
 * to define several test cases that use the same method, but with different masks.
 *
 * @author Miruna Gavrilescu
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
@Repeatable(TestCases.class)
public @interface TestCase {
    /**
     * @return the name used to select the test case. If empty, the name of the method is used.
     */
    String name() default "";

    /**
     * @return a short description of the test case, shown in the list of available test cases.
     */
    String description() default "";

    /**
     * @return the bit mask of the options active in this test case (see {@link ManualTest#aif(int, Object...)}).
     */
    int mask() default 0;

    /**
     * @return <code>true</code> if this test case is run when no test case is selected.
     */
    boolean isDefault() default false;
}
