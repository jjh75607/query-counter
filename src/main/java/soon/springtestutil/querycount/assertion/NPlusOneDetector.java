package soon.springtestutil.querycount.assertion;

import soon.springtestutil.querycount.QueryType;
import soon.springtestutil.querycount.context.QueryInfo;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 코드의 같은 자리에서 같은 SELECT 가 서로 다른 파라미터 값으로 반복 실행됐는지 찾습니다.
 *
 * <p>테스트가 같은 조회를 두 줄에서 한 번씩 부른 것은 자리가 달라 반복이 아닙니다.
 *
 * <p>파라미터까지 같은 반복은 N+1 이 아니라 중복 조회이므로 세지 않습니다. 값이 달라야
 * 부모 한 건마다 자식을 한 번씩 읽은 모양이 됩니다.
 */
final class NPlusOneDetector {

    private NPlusOneDetector() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * @param sql 반복 실행된 SELECT
     * @param callSite 반복된 자리. 모르면 {@code null}
     * @param executionCount 실행 횟수
     * @param distinctParameters 서로 달랐던 파라미터 값들
     */
    record Finding(
        String sql,
        String callSite,
        int executionCount,
        List<List<List<Object>>> distinctParameters
    ) {
    }

    private static final int MAX_FINDINGS_TO_REPORT = 3;

    /**
     * 찾은 것을 사람이 읽을 문장으로 만듭니다. 어서션 실패와 전역 검사가 같은 형식을
     * 쓰도록 여기 둡니다.
     *
     * @param verdict 첫 줄의 앞부분. 실패인지 보고인지에 따라 달라집니다
     */
    static String format(List<Finding> findings, String verdict) {
        // 같은 SQL 이 두 자리에서 반복되면 항목은 둘이고 SQL 종류는 하나다.
        long shapes = findings.stream().map(Finding::sql).distinct().count();
        StringBuilder sb = new StringBuilder(String.format("%s: %d query %s ran with different parameter values",
            verdict, shapes, shapes == 1 ? "shape" : "shapes"));

        int reportCount = Math.min(findings.size(), MAX_FINDINGS_TO_REPORT);
        for (int i = 0; i < reportCount; i++) {
            Finding finding = findings.get(i);
            sb.append(String.format("\n[%d] %d executions, %d distinct parameter values%s\n    SQL: %s\n    params: %s",
                i + 1,
                finding.executionCount(),
                finding.distinctParameters().size(),
                finding.callSite() == null ? "" : "\n    at " + finding.callSite(),
                finding.sql(),
                describeParameters(finding.distinctParameters())));
        }

        if (findings.size() > MAX_FINDINGS_TO_REPORT) {
            sb.append(String.format("\n... and %d more", findings.size() - MAX_FINDINGS_TO_REPORT));
        }

        return sb.toString();
    }

    private static String describeParameters(List<List<List<Object>>> distinctParameters) {
        return distinctParameters.stream()
            .limit(MAX_FINDINGS_TO_REPORT)
            .map(sets -> sets.size() == 1 ? sets.get(0).toString() : sets.toString())
            .collect(Collectors.joining(", "))
            + (distinctParameters.size() > MAX_FINDINGS_TO_REPORT ? ", ..." : "");
    }

    static List<Finding> detect(List<QueryInfo> queries) {
        Map<Origin, Set<List<List<Object>>>> distinctParametersByOrigin = new LinkedHashMap<>();
        Map<Origin, Integer> executionCountByOrigin = new LinkedHashMap<>();

        for (QueryInfo query : queries) {
            if (query.getQueryType() != QueryType.SELECT) {
                continue;
            }
            Origin origin = new Origin(query.getQuery(), query.getCallSite());
            distinctParametersByOrigin
                .computeIfAbsent(origin, key -> new LinkedHashSet<>())
                .add(comparable(query.getParameters()));
            executionCountByOrigin.merge(origin, 1, Integer::sum);
        }

        List<Finding> findings = new ArrayList<>();
        distinctParametersByOrigin.forEach((origin, parameters) -> {
            if (parameters.size() > 1) {
                findings.add(new Finding(origin.sql(), origin.callSite(),
                    executionCountByOrigin.get(origin), List.copyOf(parameters)));
            }
        });
        return findings;
    }

    /**
     * 반복으로 묶는 단위입니다. 자리를 모르면 {@code callSite} 가 {@code null} 이라 SQL 만으로 묶입니다.
     */
    private record Origin(String sql, String callSite) {
    }

    private static List<List<Object>> comparable(List<List<Object>> parameters) {
        return parameters.stream()
            .map(set -> set.stream().map(NPlusOneDetector::comparable).collect(Collectors.toList()))
            .collect(Collectors.toList());
    }

    // 배열은 내용이 같아도 equals 가 다르다. BINARY(16) UUID 가 이렇게 바인딩된다.
    private static Object comparable(Object value) {
        return value instanceof byte[] bytes ? "0x" + HexFormat.of().formatHex(bytes) : value;
    }

}
