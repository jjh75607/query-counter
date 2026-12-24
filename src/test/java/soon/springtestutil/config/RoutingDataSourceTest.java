package soon.springtestutil.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseBuilder;
import org.springframework.jdbc.datasource.embedded.EmbeddedDatabaseType;
import org.springframework.jdbc.datasource.lookup.AbstractRoutingDataSource;
import soon.springtestutil.querycount.assertion.QueryCounterAssertion;
import soon.springtestutil.querycount.context.QueryCountContext;

import javax.sql.DataSource;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 읽기와 쓰기 DB 를 나눠 골라 쓰는 구성에서 쿼리가 한 번만 기록되는지 확인한다.
 *
 * <p>고르는 빈과 골라지는 빈이 모두 감싸지므로 쿼리 하나가 기록하는 자리를 두 번 지난다.
 */
@DisplayName("DataSource 를 골라 쓰는 빈이 있을 때")
@SpringBootTest(
    classes = {AutoConfig.class, RoutingDataSourceTest.RoutingDataSourceConfig.class},
    properties = "query-counter.enabled=true"
)
class RoutingDataSourceTest {

    @TestConfiguration(proxyBeanMethods = false)
    static class RoutingDataSourceConfig {

        @Bean
        DataSource writeDataSource() {
            return h2();
        }

        @Bean
        DataSource readDataSource() {
            return h2();
        }

        @Bean
        DataSource routingDataSource(
            @Qualifier("writeDataSource") DataSource write,
            @Qualifier("readDataSource") DataSource read
        ) {
            AbstractRoutingDataSource routing = new AbstractRoutingDataSource() {
                @Override
                protected Object determineCurrentLookupKey() {
                    return "write";
                }
            };
            routing.setTargetDataSources(Map.of("write", write, "read", read));
            return routing;
        }

        @Bean
        @Primary
        DataSource lazyDataSource(@Qualifier("routingDataSource") DataSource routing) {
            return new LazyConnectionDataSourceProxy(routing);
        }

        @Bean
        JdbcTemplate jdbcTemplate(@Qualifier("lazyDataSource") DataSource dataSource) {
            return new JdbcTemplate(dataSource);
        }

        private static DataSource h2() {
            return new EmbeddedDatabaseBuilder()
                .setType(EmbeddedDatabaseType.H2)
                .generateUniqueName(true)
                .build();
        }

    }

    @Autowired
    JdbcTemplate jdbcTemplate;

    @BeforeEach
    void initSchema() {
        jdbcTemplate.execute("DROP TABLE IF EXISTS member");
        jdbcTemplate.execute("CREATE TABLE member (id INT PRIMARY KEY)");
        QueryCountContext.clear();
    }

    @DisplayName("쿼리 한 번 실행이 한 건으로 기록된다")
    @Test
    void queryIsRecordedOnce() {
        // given
        jdbcTemplate.queryForObject("SELECT count(*) FROM member", Integer.class);

        // expected
        QueryCounterAssertion.assertCounts()
            .select(1)
            .verify();
    }

    @DisplayName("쿼리가 DB 오류로 실패해도 그 쿼리와 다음 쿼리가 한 건씩 기록된다")
    @Test
    void failedQueryDoesNotHideTheNextOne() {
        // given
        jdbcTemplate.update("INSERT INTO member (id) VALUES (1)");
        QueryCountContext.clear();

        // when
        assertThatThrownBy(() -> jdbcTemplate.update("INSERT INTO member (id) VALUES (1)"))
            .isInstanceOf(DataIntegrityViolationException.class);
        jdbcTemplate.queryForObject("SELECT count(*) FROM member", Integer.class);

        // then
        QueryCounterAssertion.assertCounts()
            .insert(1)
            .select(1)
            .verify();
    }

}
