package soon.springtestutil.querycount.assertion;

import lombok.SneakyThrows;
import org.junit.jupiter.api.function.Executable;
import soon.springtestutil.core.context.TestContextHolder;
import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.QueryCountContext;
import soon.springtestutil.querycount.context.QueryInfo;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import java.util.regex.Pattern;

/**
 * Asserts that the number of SELECTs does not grow with the amount of data.
 *
 * <p>The same code runs twice, first with 2 rows and then with 9. A query per row makes the
 * second run issue more SELECTs, which is what an N+1 is. No expected number is written.
 *
 * <pre>{@code
 * QueryGrowthAssertion.assertSelectsStayConstant(
 *     i -> orderRepository.save(new Order("order" + i)),
 *     () -> orderService.findOrders());
 * }</pre>
 *
 * <p>Requires {@code query-counter.enabled=true} in the test configuration.
 */
public final class QueryGrowthAssertion {

    private static final int SMALL = 2;

    // 10 을 넘으면 10 건씩 묶어 읽게 고친 지연 로딩이 한 번 더 나가 실패한다.
    private static final int LARGE = 9;

    private static final int MAX_QUERIES_TO_REPORT = 3;

    private QueryGrowthAssertion() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * Fails when {@code action} runs more SELECTs after more rows were added.
     *
     * <p>Rows are added on top of each other and never removed. {@code addRow} is called with 0
     * and 1 before the first run, then with 2 to 8 before the second, so the index can be used
     * to keep unique columns unique. Each call should add one row that {@code action} reads,
     * along with associations of its own. Rows sharing one association are read once and hide
     * an N+1.
     *
     * <p>In a test transaction, the JPA persistence context is flushed and cleared before each
     * run. Otherwise the entities just saved would be served from memory and an N+1 would pass.
     * Entities the test still holds are detached afterwards.
     *
     * <p>One extra SELECT that runs a single time, and only in the second run, is not growth.
     * Spring Data sends the count query of a {@code Page} only once the page is full.
     *
     * <p>Queries run by {@code addRow} are not compared. Like {@link QueryCounterAssertion#verify()},
     * this closes what was recorded so far: assertions created earlier are verified first, and
     * the next one counts only the queries that follow.
     *
     * @param addRow adds one row, given a running index that starts at 0
     * @param action the code under test. Touch lazy associations here if the caller would
     * @throws AssertionError when the number of SELECTs grew, or when nothing could be compared
     *     because {@code addRow} wrote nothing or {@code action} ran no SELECT
     */
    public static void assertSelectsStayConstant(IntConsumer addRow, Executable action) {
        // 여기서 구간이 끊기므로, 앞에서 만들어 둔 어서션은 지금 검증하지 않으면 0건을 본다.
        QueryCounterAssertion.verifyPending();
        takeRecorded();

        addRows(addRow, 0, SMALL);
        Map<Origin, Integer> small = runAndCountSelects(action);

        addRows(addRow, SMALL, LARGE);
        Map<Origin, Integer> large = runAndCountSelects(action);

        if (large.isEmpty()) {
            throw failure(String.format("Nothing to compare: no SELECT ran with %d rows added (%d ran with %d).%n"
                    + "The result may have come from a cache. If the queries run on another thread, such as "
                    + "a server handling an HTTP request, set query-counter.other-threads.enabled=true.",
                LARGE, total(small), SMALL));
        }
        List<Origin> grown = grownQueries(small, large);
        if (total(large) > total(small) && !isSingleExtraQuery(grown, small, large)) {
            throw failure(describeGrowth(grown, small, large));
        }
    }

    // Page 조회는 첫 페이지가 다 차야 count 쿼리를 보낸다. 페이지 크기가 운영 코드에 박혀 있으면
    // 테스트에서 피할 길이 없다.
    private static boolean isSingleExtraQuery(
        List<Origin> grown,
        Map<Origin, Integer> small,
        Map<Origin, Integer> large
    ) {
        return grown.size() == 1 && !small.containsKey(grown.get(0)) && large.get(grown.get(0)) == 1;
    }

    private static void addRows(IntConsumer addRow, int from, int to) {
        for (int i = from; i < to; i++) {
            addRow.accept(i);
        }
        PersistenceContextCleaner.flushAndClear();

        List<QueryInfo> recorded = takeRecorded();
        if (recorded.stream().anyMatch(query -> query.getQueryType() != QueryType.SELECT)) {
            return;
        }
        String message = String.format(
            "Nothing to compare: addRow wrote nothing to the database when called with %d to %d.",
            from, to - 1);
        if (from > 0) {
            message += "\nAn entity created outside addRow is detached once the first run starts, so "
                + "changes to it are not saved. Load it again inside addRow.";
        } else if (recorded.isEmpty()) {
            message += "\n" + QueryCountVerifier.NO_QUERY_RECORDED_HINT;
        }
        throw failure(message);
    }

    @SneakyThrows
    private static Map<Origin, Integer> runAndCountSelects(Executable action) {
        action.execute();

        Map<Origin, Integer> counts = new LinkedHashMap<>();
        for (QueryInfo query : takeRecorded()) {
            if (query.getQueryType() == QueryType.SELECT) {
                counts.merge(Origin.of(query), 1, Integer::sum);
            }
        }
        return counts;
    }

    // callSite 는 모르면 null 이다.
    private record Origin(String sql, String callSite) {

        private static final Pattern IN_LIST = Pattern.compile("\\bin\\s*\\([?,\\s]+\\)", Pattern.CASE_INSENSITIVE);

        // in (?,?) 와 in (?,?,?) 는 묶어 읽는 건수만 다른 같은 조회다.
        static Origin of(QueryInfo query) {
            return new Origin(IN_LIST.matcher(query.getQuery()).replaceAll("in (...)"), query.getCallSite());
        }
    }

    // 버리지 않고 구간으로 남긴다. 버리면 테스트 전체를 보는 상한, 보고, 전역 N+1 검사가 못 본다.
    private static List<QueryInfo> takeRecorded() {
        QueryCountContext.mergeOtherThreadQueries();
        List<QueryInfo> recorded = QueryCountContext.getQueries();
        QueryCountContext.closeSegment();
        return recorded;
    }

    private static List<Origin> grownQueries(Map<Origin, Integer> small, Map<Origin, Integer> large) {
        return large.keySet().stream()
            .filter(origin -> growth(origin, small, large) > 0)
            .sorted(Comparator.comparingInt((Origin origin) -> growth(origin, small, large)).reversed())
            .toList();
    }

    private static String describeGrowth(
        List<Origin> grown,
        Map<Origin, Integer> small,
        Map<Origin, Integer> large
    ) {
        StringBuilder sb = new StringBuilder(String.format(
            "SELECT count grew with the data: %d with %d rows added, %d with %d rows added",
            total(small), SMALL, total(large), LARGE));

        int reportCount = Math.min(grown.size(), MAX_QUERIES_TO_REPORT);
        for (int i = 0; i < reportCount; i++) {
            Origin origin = grown.get(i);
            sb.append(String.format("%n[%d] %d -> %d executions%s%n    SQL: %s",
                i + 1,
                small.getOrDefault(origin, 0),
                large.get(origin),
                origin.callSite() == null ? "" : "\n    at " + origin.callSite(),
                origin.sql()));
        }
        if (grown.size() > MAX_QUERIES_TO_REPORT) {
            sb.append(String.format("%n... and %d more", grown.size() - MAX_QUERIES_TO_REPORT));
        }
        return sb.toString();
    }

    private static int growth(Origin origin, Map<Origin, Integer> small, Map<Origin, Integer> large) {
        return large.get(origin) - small.getOrDefault(origin, 0);
    }

    private static int total(Map<Origin, Integer> counts) {
        return counts.values().stream().mapToInt(Integer::intValue).sum();
    }

    private static AssertionError failure(String message) {
        return new AssertionError(TestContextHolder.getContextInfo() + message);
    }

}
