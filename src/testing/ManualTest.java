package testing;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

import net.xqhs.flash.FlashBoot;

/**
 * Parent class for manual tests and experiments. It contains the boilerplate needed to define several test cases in
 * the same class and to choose between them.
 * <p>
 * A test case is a method annotated with {@link TestCase}, which assembles the configuration by calling
 * {@link #a(Object...)} and {@link #aif(int, Object...)}. The subclass only needs a <code>main</code> method that calls
 * one of the <code>run</code> methods.
 * <p>
 * The test case can be chosen from the CLI (see {@link #run(Class, String[])}) or directly from the code (see
 * {@link #run(Class, String)}, {@link #run(Class, String, int)}, {@link #runMask(Class, String, int)}). If no test case
 * is chosen, the test case with {@link TestCase#isDefault()} is run, or the only test case, if there is only one.
 * Otherwise, the list of available test cases is printed.
 *
 * @author Miruna Gavrilescu
 */
public abstract class ManualTest {
    /**
     * The prefix of the CLI argument used to choose the test case.
     */
    public static final String	CASE_ARGUMENT	= "case:";
    /**
     * The name of the system property used to choose the test case.
     */
    public static final String	CASE_PROPERTY	= "case";

    /**
     * The mask of the test case being run.
     */
    protected int				test			= 0;
    /**
     * The configuration (CLI arguments for Flash-MAS) assembled by the test case.
     */
    private StringBuilder		config			= new StringBuilder();

    /**
     * Adds all the given elements to the configuration, converted to {@link String} and separated by spaces.
     *
     * @param elements
     *            -- the elements to add.
     */
    protected void a(Object... elements) {
        for(Object element : elements)
            config.append(" ").append(element);
    }

    /**
     * Adds the given elements to the configuration only if the condition is true.
     *
     * @param condition
     *            -- the condition.
     * @param elements
     *            -- the elements to add.
     */
    protected void aif(boolean condition, Object... elements) {
        if(condition)
            a(elements);
    }

    /**
     * Adds the given elements to the configuration only if the mask has a non-empty intersection with the mask of the
     * current test case.
     *
     * @param mask
     *            -- the mask.
     * @param elements
     *            -- the elements to add.
     */
    protected void aif(int mask, Object... elements) {
        aif(has(mask), elements);
    }

    /**
     * @param mask
     *            -- the mask.
     * @return <code>true</code> if the mask has a non-empty intersection with the mask of the current test case.
     */
    protected boolean has(int mask) {
        return (test & mask) != 0;
    }

    /**
     * Starts Flash-MAS with the assembled configuration. It can be overridden by subclasses which need to start the
     * deployment differently.
     *
     * @param args
     *            -- the configuration, as CLI arguments.
     */
	@SuppressWarnings("static-method")
	protected void start(String[] args) {
        FlashBoot.main(args);
    }

    /**
     * Runs a test case chosen from the CLI arguments. The test case is chosen, in this order, from: the
     * <code>case:name</code> argument; the <code>case</code> system property (<code>-Dcase=name</code>); the default
     * test case.
     *
     * @param testClass
     *            -- the class containing the test cases.
     * @param args
     *            -- the CLI arguments. <code>case:name</code> chooses the test case; the other arguments are added at
     *            the end of the configuration.
     */
    public static void run(Class<? extends ManualTest> testClass, String[] args) {
        String chosen = System.getProperty(CASE_PROPERTY);
        StringBuilder extraArgs = new StringBuilder();
        for(String arg : args)
            if(arg.startsWith(CASE_ARGUMENT))
                chosen = arg.substring(CASE_ARGUMENT.length());
            else
                extraArgs.append(" ").append(arg);
        execute(testClass, chosen, 0, null, extraArgs.toString());
    }

    /**
     * Runs the given test case.
     *
     * @param testClass
     *            -- the class containing the test cases.
     * @param testCase
     *            -- the name of the test case. If <code>null</code>, the default test case is run.
     */
    public static void run(Class<? extends ManualTest> testClass, String testCase) {
        execute(testClass, testCase, 0, null, "");
    }

    /**
     * Runs the given test case, with some options added to its mask.
     *
     * @param testClass
     *            -- the class containing the test cases.
     * @param testCase
     *            -- the name of the test case. If <code>null</code>, the default test case is run.
     * @param addedMask
     *            -- options to add (with OR) to the mask of the test case.
     */
    public static void run(Class<? extends ManualTest> testClass, String testCase, int addedMask) {
        execute(testClass, testCase, addedMask, null, "");
    }

    /**
     * Runs the given test case, with a mask which replaces the mask of the test case.
     *
     * @param testClass
     *            -- the class containing the test cases.
     * @param testCase
     *            -- the name of the test case. If <code>null</code>, the default test case is run.
     * @param mask
     *            -- the mask to use instead of the mask of the test case.
     */
    public static void runMask(Class<? extends ManualTest> testClass, String testCase, int mask) {
        execute(testClass, testCase, 0, Integer.valueOf(mask), "");
    }

    /**
     * Finds the test case, runs it to assemble the configuration, and starts Flash-MAS.
     *
     * @param testClass
     *            -- the class containing the test cases.
     * @param testCase
     *            -- the name of the test case. If <code>null</code>, the default test case is run.
     * @param addedMask
     *            -- options to add (with OR) to the mask of the test case.
     * @param replacedMask
     *            -- if not <code>null</code>, the mask to use instead of the mask of the test case.
     * @param extraArgs
     *            -- arguments to add at the end of the configuration.
     */
    private static void execute(Class<? extends ManualTest> testClass, String testCase, int addedMask,
                                Integer replacedMask, String extraArgs) {
        // find all test cases
        Map<String, Method> methods = new LinkedHashMap<>();
        Map<String, TestCase> cases = new LinkedHashMap<>();
        String defaultCase = null;
        for(Method method : testClass.getDeclaredMethods())
            for(TestCase annotation : method.getAnnotationsByType(TestCase.class)) {
                String name = annotation.name().isEmpty() ? method.getName() : annotation.name();
                if(cases.containsKey(name))
                    throw new IllegalStateException("Duplicate test case name: " + name);
                methods.put(name, method);
                cases.put(name, annotation);
                if(annotation.isDefault()) {
                    if(defaultCase != null)
                        throw new IllegalStateException(
                                "More than one default test case: " + defaultCase + ", " + name);
                    defaultCase = name;
                }
            }

        // choose the test case
        String chosen = testCase != null ? testCase : defaultCase;
        if(chosen == null && cases.size() == 1)
            chosen = cases.keySet().iterator().next();
        if(chosen == null || !cases.containsKey(chosen)) {
            System.out.println(chosen == null ? "No test case chosen." : "Unknown test case: " + chosen);
            System.out.println("Choose a test case with " + CASE_ARGUMENT + "<name>. Available test cases:");
            for(Map.Entry<String, TestCase> entry : cases.entrySet())
                System.out.println("  " + entry.getKey() + " -- " + entry.getValue().description());
            return;
        }

        // run the test case
        try {
            ManualTest test = testClass.getDeclaredConstructor().newInstance();
            test.test = replacedMask != null ? replacedMask.intValue() : cases.get(chosen).mask() | addedMask;
            Method method = methods.get(chosen);
            method.setAccessible(true);
            method.invoke(test);
            test.config.append(extraArgs);
            String configuration = test.config.toString().trim();
            System.out.println("Running test case [" + chosen + "] (mask " + Integer.toBinaryString(test.test)
                    + ") with configuration: " + configuration);
            test.start(configuration.isEmpty() ? new String[0] : configuration.split("\\s+"));
        } catch(InvocationTargetException e) {
            throw new RuntimeException("Test case " + chosen + " failed", e.getCause());
        } catch(ReflectiveOperationException e) {
            throw new RuntimeException("Cannot run test case " + chosen, e);
        }
    }
}