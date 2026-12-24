package soon.springtestutil.querycount.extension;

import org.springframework.core.env.Environment;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;
import soon.springtestutil.config.QueryCounterSettings;
import soon.springtestutil.core.context.TestContextHolder;
import soon.springtestutil.querycount.NPlusOneCheck;
import soon.springtestutil.querycount.assertion.NPlusOneWatch;
import soon.springtestutil.querycount.assertion.QueryCounterAssertion;
import soon.springtestutil.querycount.assertion.QueryLimitWatch;
import soon.springtestutil.querycount.context.QueryCountContext;

/**
 * Wires query-counter into every Spring test without requiring an annotation.
 *
 * <p>Registered through {@code META-INF/spring.factories}, so the Spring TestContext
 * framework picks it up as soon as this library is on the test classpath. No
 * {@code @ExtendWith} is needed.
 *
 * <p>Responsibilities:
 *
 * <ul>
 * <li>Isolate tests by clearing the recorded queries before and after each test method.
 * <li>Record the test class and method name so that assertion failures identify the test.
 * <li>Verify assertions that were created but never verified, so a forgotten
 *     {@code verify()} cannot make a test pass silently.
 * </ul>
 *
 * <p>This listener never touches the application context. Resolving whether the library
 * is enabled through {@code testContext.getApplicationContext()} would force the context
 * to load, which is unacceptable for a listener that runs for every Spring test. Clearing
 * thread local state is harmless whether the library is enabled or not, so it is done
 * unconditionally.
 */
public class QueryCountTestExecutionListener implements TestExecutionListener {

    @Override
    public void beforeTestMethod(TestContext testContext) {
        TestContextHolder.setContext(
            testContext.getTestClass().getName(),
            testContext.getTestMethod().getName()
        );

        QueryCounterAssertion.clearPending();
        QueryCountContext.clear();
    }

    @Override
    public void afterTestMethod(TestContext testContext) {
        try {
            // 테스트가 다른 이유로 이미 실패했으면 자동 검증을 건너뛴다.
            // 그러지 않으면 진짜 실패 위에 쿼리 카운트 실패가 덮여 원인이 가려진다.
            if (testContext.getTestException() == null) {
                // 판정보다 먼저 합친다. 합치기 전에 판정하면 합친 의미가 없다.
                QueryCountContext.mergeOtherThreadQueries();
                QueryCounterAssertion.verifyPending();
                recoverSettingsIfNoQueryRan(testContext);
                NPlusOneWatch.run();
                QueryLimitWatch.run();
            }
        }
        finally {
            QueryCounterAssertion.clearPending();
            TestContextHolder.clearContext();
            QueryCountContext.clear();
        }
    }

    /**
     * 되살리지 않으면 0건 보고가 사라지고, 쿼리가 전부 다른 스레드에서 나간 테스트는 N+1 검사가
     * 꺼진 것으로 읽힌다. 로딩을 강제하지 않으려고 <b>이미 떠 있는 컨텍스트만</b> 읽는다.
     */
    private void recoverSettingsIfNoQueryRan(TestContext testContext) {
        // JUnit 확장을 함께 붙인 테스트는 확장이 먼저 판정하고 비웠다. 되살리면 0건으로 또 보고한다.
        if (!TestContextHolder.isInTest()) {
            return;
        }
        boolean limitArrived = QueryCountContext.getQueryLimit().isActive();
        boolean checkArrived = QueryCountContext.getNPlusOneCheck() != NPlusOneCheck.OFF;
        if ((limitArrived && checkArrived) || !testContext.hasApplicationContext()) {
            return;
        }
        Environment environment = testContext.getApplicationContext().getEnvironment();
        if (!limitArrived) {
            QueryCountContext.requestQueryLimit(QueryCounterSettings.queryLimit(environment));
        }
        if (!checkArrived) {
            QueryCountContext.requestNPlusOneCheck(QueryCounterSettings.nPlusOneCheck(environment));
        }
    }

}
