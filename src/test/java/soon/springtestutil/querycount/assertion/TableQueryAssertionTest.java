package soon.springtestutil.querycount.assertion;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.QueryCountContext;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TableQueryAssertionTest {

    @AfterEach
    void tearDown() {
        QueryCountContext.clear();
    }

    @Test
    @DisplayName("TableQueryAssertion은 체이닝을 통해 여러 쿼리 타입을 설정할 수 있다")
    void shouldSupportMethodChaining() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member");
        QueryCountContext.addQuery(QueryType.INSERT, "INSERT INTO member (id) VALUES (1)");
        QueryCountContext.addQuery(QueryType.UPDATE, "UPDATE member SET name='test'");
        QueryCountContext.addQuery(QueryType.DELETE, "DELETE FROM member WHERE id=1");

        // expected
        QueryCounterAssertion.assertCounts().forTable("member")
            .select(1)
            .insert(1)
            .update(1)
            .delete(1)
            .verify();
    }

    @Test
    @DisplayName("동일 테이블을 여러 번 참조해도 마지막 설정이 적용된다")
    void shouldUseLastSettingForSameTable() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member");
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member");

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("member").select(1)
            .forTable("member").select(2)
            .verify();
    }

    @Test
    @DisplayName("others 쿼리 타입을 검증할 수 있다")
    void shouldVerifyOthersQueryType() {
        // given
        QueryCountContext.addQuery(QueryType.OTHERS, "TRUNCATE TABLE test");

        // expected
        QueryCounterAssertion.assertCounts()
            .others(1)
            .verify();
    }

    @Test
    @DisplayName("테이블별 maxExecutionTimeMs 설정이 독립적으로 적용된다")
    void shouldApplyMaxExecutionTimeIndependentlyPerTable() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member", 80L);
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM product", 150L);

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("member").select(1).maxExecutionTimeMs(100)
            .forTable("product").select(1).maxExecutionTimeMs(200)
            .verify();
    }

    @Test
    @DisplayName("테이블별 maxExecutionTimeMs 초과 시 해당 테이블 정보가 에러에 포함된다")
    void shouldIncludeTableNameInExecutionTimeError() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member", 150L);

        // expected
        assertThatThrownBy(() -> QueryCounterAssertion.assertCounts()
            .forTable("member").select(1).maxExecutionTimeMs(100)
            .verify()
        )
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("Table 'member'")
            .hasMessageContaining("execution time assertion failed");
    }

    @Test
    @DisplayName("forTable에서 forTables로 전환할 수 있다")
    void shouldSwitchFromForTableToForTables() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member");
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM orders");
        QueryCountContext.addQuery(QueryType.INSERT, "INSERT INTO product (id) VALUES (1)");

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("product").insert(1)
            .forTables("member", "orders").select(2)
            .verify();
    }

    @Test
    @DisplayName("쿼리 카운트 없이 maxExecutionTimeMs만 설정해도 검증된다")
    void shouldVerifyOnlyExecutionTimeWithoutCount() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "SELECT * FROM member", 50L);

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("member").maxExecutionTimeMs(100)
            .verify();
    }

    @ParameterizedTest
    @ValueSource(strings = {
        "select * from MEMBER",
        "select * from \"member\"",
        "select * from `member`",
        "select * from [member]",
        "select * from public.member",
        "select * from \"public\".\"member\"",
        "select * from [dbo].[Member]"
    })
    @DisplayName("SQL 에 따옴표나 스키마가 붙거나 대소문자가 달라도 테이블 이름만으로 찾는다")
    void shouldMatchTableRegardlessOfQuotingSchemaAndCase(String sql) {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, sql, 150L);

        // expected
        assertThatThrownBy(() -> QueryCounterAssertion.assertCounts()
            .forTable("member").select(0).maxExecutionTimeMs(100)
            .verify())
            .hasMessageContaining("expected 0, but was 1");
        QueryCountContext.addQuery(QueryType.SELECT, sql);
        assertThatThrownBy(() -> QueryCounterAssertion.assertCounts()
            .forTables("member").select(0)
            .verify())
            .hasMessageContaining("expected 0, but was 1");
    }

    @Test
    @DisplayName("스키마까지 적으면 그 스키마의 테이블만 센다")
    void shouldCountOnlyTheGivenSchema() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "select * from sales.member");
        QueryCountContext.addQuery(QueryType.SELECT, "select * from audit.member");

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("sales.member").select(1)
            .forTable("member").select(2)
            .verify();
    }

    @Test
    @DisplayName("이름의 일부만 같은 테이블은 세지 않는다")
    void shouldNotMatchPartialName() {
        // given
        QueryCountContext.addQuery(QueryType.SELECT, "select * from team_member");

        // expected
        QueryCounterAssertion.assertCounts()
            .forTable("member").select(0)
            .verify();
    }

}
