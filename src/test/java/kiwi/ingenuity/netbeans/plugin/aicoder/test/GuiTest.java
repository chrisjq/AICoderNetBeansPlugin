package kiwi.ingenuity.netbeans.plugin.aicoder.test;

import java.awt.GraphicsEnvironment;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.extension.ConditionEvaluationResult;
import org.junit.jupiter.api.extension.ExecutionCondition;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;

@Target({ElementType.TYPE, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Tag("gui")
@ExtendWith(GuiTest.HeadfulCondition.class)
public @interface GuiTest {

    /**
     * Enables GUI tests when a display is available, and also on CI: a CI run must fail loudly when its display is
     * missing instead of silently skipping the UI tests.
     */
    final class HeadfulCondition implements ExecutionCondition {

        private static final AtomicBoolean REPORTED = new AtomicBoolean();

        @Override
        public ConditionEvaluationResult evaluateExecutionCondition(ExtensionContext context) {
            if (!GraphicsEnvironment.isHeadless() || System.getenv("CI") != null) {
                return ConditionEvaluationResult.enabled("display available or CI run");
            }
            if (REPORTED.compareAndSet(false, true)) {
                System.out.println("UI tests skipped: no display");
            }
            return ConditionEvaluationResult.disabled("UI tests skipped: no display");
        }
    }
}
