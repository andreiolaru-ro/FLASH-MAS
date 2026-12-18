package test.unnamedEntities;

import net.xqhs.flash.FlashBoot;

/**
 * Tests :auto: for a category not in auto_names, and auto_names without "all", ending without a hash length.
 */
public class BootNoAll {
    /**
     * @param args
     *            - not used
     */
    public static void main(String[] args) {
        String test_args = "";
        test_args += " -auto_names agent:5:node -package testing -loader agent:composite";
        test_args += " -node -pylon local::auto:";
        test_args += " -agent composite: -shard PingTest otherAgent:A -shard messaging";
        test_args += " -agent composite:A -shard PingBackTest -shard messaging";
        test_args += " -agent composite::auto: -agent composite::auto:bond";

        FlashBoot.main(test_args.split(" "));
    }
}
