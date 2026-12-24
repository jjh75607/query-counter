package soon.springtestutil.querycount.assertion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.OtherThreadQueries;
import soon.springtestutil.querycount.context.QueryCountContext;
import soon.springtestutil.querycount.context.QueryInfo;
import soon.springtestutil.querycount.extension.QueryCountTestExtension;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static soon.springtestutil.querycount.assertion.QueryGrowthAssertion.assertSelectsStayConstant;

// DB 없이 기록만 넣어 판정과 메시지를 본다. 실제 지연 로딩은 QueryGrowthExampleTest 가 본다.
@DisplayName("데이터를 늘려 SELECT 수가 따라 느는지 검증한다")
@ExtendWith(QueryCountTestExtension.class)
class QueryGrowthAssertionTest {

    private final List<Integer> rows = new ArrayList<>();

    private void addRow(int index) {
        rows.add(index);
        QueryCountContext.addQuery(QueryType.INSERT, "insert into member");
    }

    private static void select(String sql) {
        QueryCountContext.addQuery(QueryType.SELECT, sql);
    }

    @DisplayName("한 건마다 조회가 붙으면 건수별 횟수와 늘어난 SQL 만 보여주며 실패한다")
    @Test
    void growingSelectsShouldFailWithCountsAndSql() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow, () -> {
            select("select * from member");
            rows.forEach(row -> select("select * from team where id=?"));
        }))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("SELECT count grew with the data: 3 with 2 rows added, 10 with 9 rows added")
            .hasMessageContaining("[1] 2 -> 9 executions")
            .hasMessageContaining("SQL: select * from team where id=?")
            .hasMessageNotContaining("select * from member");
    }

    @DisplayName("값이 SQL 문자열에 박혀 매번 다른 문장이어도 총 횟수가 늘면 실패한다")
    @Test
    void inlinedValuesShouldStillFail() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow,
            () -> rows.forEach(row -> select("select * from team where id=" + row))))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("[1] 0 -> 1 executions")
            .hasMessageContaining("... and 4 more");
    }

    @DisplayName("데이터가 늘어도 조회 수가 그대로면 통과한다")
    @Test
    void constantSelectsShouldPass() {
        // when, then
        assertThatCode(() -> assertSelectsStayConstant(this::addRow, () -> select("select * from member")))
            .doesNotThrowAnyException();
    }

    @DisplayName("데이터를 만드는 코드에 넘기는 번호는 두 번에 걸쳐도 겹치지 않는다")
    @Test
    void rowIndexShouldNeverRepeat() {
        // when
        assertSelectsStayConstant(this::addRow, () -> select("select * from member"));

        // then
        assertThat(rows).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
    }

    @DisplayName("데이터가 많을 때만 한 번 나간 조회가 하나뿐이면 늘어난 것으로 보지 않는다")
    @Test
    void singleExtraSelectShouldPass() {
        // when, then
        assertThatCode(() -> assertSelectsStayConstant(this::addRow, () -> {
            select("select * from member limit 5");
            if (rows.size() >= 5) {
                select("select count(*) from member");
            }
        }))
            .doesNotThrowAnyException();
    }

    @DisplayName("데이터가 많을 때만 나간 조회가 하나여도 두 번 이상 나갔으면 실패한다")
    @Test
    void repeatedNewSelectShouldFail() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow, () -> {
            select("select * from member");
            rows.stream().skip(7).forEach(row -> select("select * from team where id=?"));
        }))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("[1] 0 -> 2 executions");
    }

    @DisplayName("IN 에 넣는 값의 개수만 달라진 조회는 같은 조회로 본다")
    @Test
    void inListLengthShouldBeIgnored() {
        // when, then - 묶어 읽게 고친 페이지 조회다. 따로 보면 count 쿼리와 겹쳐 둘이 늘어난 것이 된다
        assertThatCode(() -> assertSelectsStayConstant(this::addRow, () -> {
            select("select * from member limit 5");
            select("select * from team where id in (" + "?,".repeat(Math.min(rows.size(), 5) - 1) + "?)");
            if (rows.size() >= 5) {
                select("select count(*) from member");
            }
        }))
            .doesNotThrowAnyException();
    }

    @DisplayName("데이터를 만들면서 나간 조회는 비교에 넣지 않는다")
    @Test
    void selectsInAddRowShouldNotBeCompared() {
        // when, then
        assertThatCode(() -> assertSelectsStayConstant(index -> {
            select("select next value for member_seq");
            addRow(index);
        }, () -> select("select * from member")))
            .doesNotThrowAnyException();
    }

    @DisplayName("기록된 쿼리가 하나도 없으면 통과시키지 않고 설정을 안내한다")
    @Test
    void nothingRecordedShouldFailWithHint() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(index -> { }, () -> { }))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("called with 0 to 1")
            .hasMessageContaining(QueryCountVerifier.NO_QUERY_RECORDED_HINT);
    }

    @DisplayName("두 번째 데이터가 저장되지 않았으면 통과시키지 않고 분리된 엔티티를 안내한다")
    @Test
    void rowsNotSavedInSecondRoundShouldFail() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(index -> {
            if (index < 2) {
                addRow(index);
            }
        }, () -> select("select * from member")))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("called with 2 to 8")
            .hasMessageContaining("detached")
            .hasMessageNotContaining("query-counter.enabled");
    }

    @DisplayName("데이터가 많을 때 조회가 하나도 없으면 캐시에서 읽은 것이라 통과시키지 않는다")
    @Test
    void noSelectInSecondRunShouldFail() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow, () -> {
            if (rows.size() == 2) {
                select("select * from member");
            }
        }))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("no SELECT ran with 9 rows added (1 ran with 2)");
    }

    @DisplayName("다른 스레드에서 나간 조회도 합쳐서 센다")
    @Test
    void otherThreadSelectsShouldBeCounted() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow,
            () -> rows.forEach(row -> OtherThreadQueries.add(
                new QueryInfo(QueryType.SELECT, "select * from team where id=?")))))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("2 with 2 rows added, 9 with 9 rows added");
    }

    @DisplayName("앞에서 만들고 verify() 를 안 부른 어서션은 그때까지의 쿼리로 검증한다")
    @Test
    void pendingAssertionShouldBeVerifiedFirst() {
        // given
        select("select * from team");
        QueryCounterAssertion.assertCounts().select(ExpectedCount.atMost(0));

        // when, then - 뒤로 미루면 구간이 끊겨 0건을 보고 통과한다
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow, () -> select("select * from member")))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("expected at most 0, but was 1");
    }

    @DisplayName("다음 어서션은 0부터 세고 테스트 전체를 보는 검사에는 모든 쿼리가 남는다")
    @Test
    void recordedQueriesShouldBeKeptAsSegments() {
        // given
        select("select * from team");

        // when
        assertSelectsStayConstant(this::addRow, () -> select("select * from member"));

        // then
        assertThat(QueryCountContext.getQueries()).isEmpty();
        assertThat(QueryCountContext.getSegments())
            .extracting(List::size)
            .containsExactly(1, 2, 1, 7, 1);
    }

    @DisplayName("검증 대상이 던진 체크 예외는 감싸지 않고 그대로 나간다")
    @Test
    void checkedExceptionShouldNotBeWrapped() {
        // when, then
        assertThatThrownBy(() -> assertSelectsStayConstant(this::addRow, () -> {
            throw new IOException("응답을 읽지 못했다");
        }))
            .isExactlyInstanceOf(IOException.class);
    }

}
