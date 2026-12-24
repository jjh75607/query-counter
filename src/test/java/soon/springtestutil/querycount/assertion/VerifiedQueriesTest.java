package soon.springtestutil.querycount.assertion;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import soon.springtestutil.core.context.TestContextHolder;
import soon.springtestutil.querycount.NPlusOneCheck;
import soon.springtestutil.querycount.QueryLimit;
import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.QueryCountContext;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@code verify()} 는 다음 검증이 앞의 쿼리를 다시 세지 않게 기록을 끊는다. 그 쿼리를 아예
 * 버리면 테스트 전체를 보는 검사들이 0건으로 읽는다.
 */
@DisplayName("verify() 로 검증을 마친 쿼리")
class VerifiedQueriesTest {

    private static final String SELECT_TEAM = "select * from team where id = ?";

    private Logger logger;

    private ListAppender<ILoggingEvent> appender;

    @BeforeEach
    void setUp() {
        QueryCounterAssertion.clearPending();
        QueryCountContext.clear();
        TestContextHolder.setContext("SomeClass", "someMethod");
        logger = (Logger) LoggerFactory.getLogger(QueryLimitWatch.class);
        appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
    }

    @AfterEach
    void tearDown() {
        logger.detachAppender(appender);
        QueryCounterAssertion.clearPending();
        QueryCountContext.clear();
        TestContextHolder.clearContext();
    }

    private void selectTeam(int id) {
        QueryCountContext.addQuery(QueryType.SELECT, SELECT_TEAM, 1L, List.of(List.of(id)));
    }

    private List<String> reported() {
        return appender.list.stream().map(ILoggingEvent::getFormattedMessage).toList();
    }

    @DisplayName("쿼리 수 보고에 검증 전후의 쿼리가 모두 들어간다")
    @Test
    void reportCountsVerifiedQueries() {
        // given
        QueryCountContext.requestQueryLimit(QueryLimit.of(0, true));
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(1).verify();
        selectTeam(1);

        // when
        QueryLimitWatch.run();

        // then
        assertThat(reported()).singleElement().asString().contains("2 queries");
    }

    @DisplayName("verify() 를 안 부른 어서션을 자동 검증해도 보고에서 빠지지 않는다")
    @Test
    void reportCountsQueriesVerifiedAutomatically() {
        // given
        QueryCountContext.requestQueryLimit(QueryLimit.of(0, true));
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(1);

        // when
        QueryCounterAssertion.verifyPending();
        QueryLimitWatch.run();

        // then
        assertThat(reported()).singleElement().asString().contains("1 queries");
    }

    @DisplayName("검증을 마친 쿼리까지 세어 상한을 넘으면 실패한다")
    @Test
    void limitCountsVerifiedQueries() {
        // given
        QueryCountContext.requestQueryLimit(QueryLimit.of(2, false));
        selectTeam(1);
        selectTeam(1);
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(3).verify();

        // when, then
        assertThatThrownBy(QueryLimitWatch::run)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("3 queries ran");
    }

    @DisplayName("다음 verify() 는 앞에서 검증한 쿼리를 다시 세지 않는다")
    @Test
    void nextVerifyStartsFromZero() {
        // given - 두 번째 호출은 캐시에서 나와 쿼리가 없는 상황이다
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(1).verify();

        // when, then
        assertThatCode(() -> QueryCounterAssertion.assertCounts().select(0).verify())
            .doesNotThrowAnyException();
    }

    @DisplayName("verify() 바로 뒤에 따로 적은 noNPlusOne() 도 방금 검증한 쿼리에서 N+1 을 찾는다")
    @Test
    void noNPlusOneRightAfterVerifySeesTheSameQueries() {
        // given
        selectTeam(1);
        selectTeam(2);
        QueryCounterAssertion.assertCounts().select(2).verify();

        // when, then
        assertThatThrownBy(() -> QueryCounterAssertion.assertCounts().noNPlusOne().verify())
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("N+1 assertion failed")
            .hasMessageNotContaining("No query was recorded");
    }

    @DisplayName("전역 N+1 검사는 검증을 마친 쿼리 안의 N+1 도 찾는다")
    @Test
    void globalCheckSeesVerifiedQueries() {
        // given
        QueryCountContext.requestNPlusOneCheck(NPlusOneCheck.FAIL);
        selectTeam(1);
        selectTeam(2);
        QueryCounterAssertion.assertCounts().select(2).verify();

        // when, then
        assertThatThrownBy(NPlusOneWatch::run)
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("N+1 check failed");
    }

    @DisplayName("verify() 로 나뉜 구간에서 한 번씩 나간 조회는 전역 검사가 N+1 로 묶지 않는다")
    @Test
    void globalCheckDoesNotJoinQueriesAcrossVerify() {
        // given
        QueryCountContext.requestNPlusOneCheck(NPlusOneCheck.FAIL);
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(1).verify();
        selectTeam(2);
        QueryCounterAssertion.assertCounts().select(1).verify();

        // when, then
        assertThatCode(NPlusOneWatch::run).doesNotThrowAnyException();
    }

    @DisplayName("clear() 를 직접 부르면 검증을 마친 쿼리까지 비워진다")
    @Test
    void clearDiscardsVerifiedQueries() {
        // given
        selectTeam(1);
        QueryCounterAssertion.assertCounts().select(1).verify();

        // when
        QueryCountContext.clear();
        QueryCountContext.requestQueryLimit(QueryLimit.of(0, true));
        QueryLimitWatch.run();

        // then
        assertThat(reported()).singleElement().asString().contains("0 queries");
    }

    @DisplayName("테스트 경계를 알 수 없으면 검증을 마친 쿼리를 쌓아 두지 않는다")
    @Test
    void verifiedQueriesAreNotKeptOutsideTest() {
        // given - 우리 리스너가 안 도는 구성이라 비워 줄 사람이 없다
        TestContextHolder.clearContext();
        selectTeam(1);

        // when
        QueryCounterAssertion.assertCounts().select(1).verify();

        // then
        assertThat(QueryCountContext.getSegments()).isEmpty();
    }

}
