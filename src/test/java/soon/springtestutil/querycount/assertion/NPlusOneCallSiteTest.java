package soon.springtestutil.querycount.assertion;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import soon.springtestutil.config.AutoConfig;
import soon.springtestutil.querycount.NPlusOneCheck;
import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.QueryCountContext;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("N+1 검사는 코드의 같은 자리에서 반복된 조회만 보고한다")
@EnableAutoConfiguration
@SpringBootTest(classes = AutoConfig.class, properties = {
    "query-counter.enabled=true",
    "query-counter.other-threads.enabled=true"
})
class NPlusOneCallSiteTest {

    @Autowired
    JdbcTemplate jdbcTemplate;

    @BeforeEach
    void initSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS team");
        jdbcTemplate.execute("CREATE TABLE team (id INT PRIMARY KEY, parent_id INT)");
        jdbcTemplate.update("INSERT INTO team VALUES (1, 2), (2, 3), (3, NULL)");
        QueryCountContext.clear();
    }

    private Integer findParentId(int id) {
        return jdbcTemplate.queryForObject("SELECT parent_id FROM team WHERE id = ?", Integer.class, id);
    }

    private void findParentIdsInLoop(int... ids) {
        for (int id : ids) {
            findParentId(id);
        }
    }

    private void walkUpToRoot(Integer id) {
        Integer parentId = findParentId(id);
        if (parentId != null) {
            walkUpToRoot(parentId);
        }
    }

    private void assertNoNPlusOne() {
        QueryCounterAssertion.assertCounts().noNPlusOne().verify();
    }

    @DisplayName("같은 조회를 두 줄에서 한 번씩 부르면 값이 달라도 보고하지 않는다")
    @Test
    void passesWhenEachLineReadsOnce() {
        // given
        findParentId(1);
        findParentId(2);

        // expected
        assertThatCode(this::assertNoNPlusOne).doesNotThrowAnyException();
    }

    @DisplayName("전역 검사도 두 줄에서 한 번씩 부른 조회는 보고하지 않는다")
    @Test
    void globalCheckPassesWhenEachLineReadsOnce() {
        // given
        findParentId(1);
        findParentId(2);
        QueryCountContext.requestNPlusOneCheck(NPlusOneCheck.FAIL);

        // expected
        assertThatCode(NPlusOneWatch::run).doesNotThrowAnyException();
        QueryCountContext.clear();
    }

    @DisplayName("반복문에서 부른 조회는 보고하고 어느 줄에서 나갔는지 적는다")
    @Test
    void failsWithCallSiteWhenLoopRepeatsRead() {
        // given
        findParentIdsInLoop(1, 2, 3);

        // expected
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("3 executions")
            .hasMessageContaining("at NPlusOneCallSiteTest.findParentId:");
    }

    @DisplayName("반복문이 든 메서드를 두 줄에서 부르면 줄마다 따로 보고한다")
    @Test
    void reportsEachCallerOfRepeatingMethod() {
        // given
        findParentIdsInLoop(1, 2);
        findParentIdsInLoop(1, 2, 3);

        // expected
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("N+1 assertion failed: 1 query shape ran")
            .hasMessageContaining("[1] 2 executions")
            .hasMessageContaining("[2] 3 executions");
    }

    @DisplayName("부모를 따라 올라가는 재귀는 깊이마다 스택이 달라도 보고한다")
    @Test
    void failsWhenRecursionRepeatsRead() {
        // given
        walkUpToRoot(1);

        // expected - 1, 2, 3 을 차례로 읽는다. 첫 단계에는 재귀 호출 줄이 스택에 없다
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("2 executions");
    }

    @DisplayName("다른 스레드의 반복문에서 나간 조회도 보고하고 자리를 적는다")
    @Test
    void failsWithCallSiteWhenOtherThreadRepeatsRead() {
        // given
        runOnServerThread(() -> findParentIdsInLoop(1, 2));

        // expected
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("at NPlusOneCallSiteTest.findParentId:");
    }

    @DisplayName("서버 스레드의 스택에는 테스트의 줄이 없어 두 줄에서 한 번씩 보낸 요청도 보고한다")
    @Test
    void failsWhenTwoLinesSendSameRequestToServerThread() {
        // given - 알고 있는 한계다. README 에 적어 둔 오탐이 실제로 이렇게 난다
        sendRequest(1);
        sendRequest(2);

        // expected
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("2 executions");
    }

    private void sendRequest(int id) {
        runOnServerThread(() -> findParentId(id));
    }

    private void runOnServerThread(Runnable request) {
        ExecutorService server = Executors.newSingleThreadExecutor();
        try {
            server.submit(request).get();
        }
        catch (Exception e) {
            throw new IllegalStateException(e);
        }
        finally {
            server.shutdown();
        }
    }

    @DisplayName("자리를 모르는 기록은 SQL 만으로 묶어 보고한다")
    @Test
    void failsWithoutCallSiteWhenUnknown() {
        // given - 리스너를 거치지 않은 기록에는 자리가 없다
        String sql = "SELECT parent_id FROM team WHERE id = ?";
        QueryCountContext.addQuery(QueryType.SELECT, sql, 1L, List.of(List.of(1)));
        QueryCountContext.addQuery(QueryType.SELECT, sql, 1L, List.of(List.of(2)));

        // expected
        assertThatThrownBy(this::assertNoNPlusOne)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("2 executions")
            .hasMessageNotContaining("\n    at ");
    }

}
