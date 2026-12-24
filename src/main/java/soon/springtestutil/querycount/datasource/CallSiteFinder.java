package soon.springtestutil.querycount.datasource;

import java.net.URL;
import java.security.CodeSource;
import java.util.List;
import java.util.stream.Collectors;

import static java.lang.StackWalker.Option.RETAIN_CLASS_REFERENCE;

/**
 * 지금 나가는 쿼리를 애플리케이션 코드의 어느 자리가 불렀는지 찾습니다.
 *
 * <p>호출 스택에서 라이브러리 프레임을 걷어내고 남은 것 전부가 자리입니다. 가장 안쪽 줄만 보면
 * 테스트 두 줄이 같은 서비스 메서드를 부른 것과 반복문이 부른 것이 갈리지 않습니다.
 */
final class CallSiteFinder {

    private static final StackWalker STACK_WALKER = StackWalker.getInstance(RETAIN_CLASS_REFERENCE);

    // 빠뜨린 라이브러리는 자리에 남을 뿐이라 대개 해가 없다. 스택이 호출마다 달라질 수 있는 것과
    // 메시지 첫 줄에 나올 만한 것을 적는다.
    private static final List<String> LIBRARY_PREFIXES = List.of(
        "java.", "javax.", "jakarta.", "jdk.", "sun.", "com.sun.",
        "org.springframework.", "org.hibernate.", "org.apache.", "org.aspectj.", "io.micrometer.",
        "net.ttddyy.", "com.zaxxer.", "com.p6spy.", "org.h2.", "org.hsqldb.", "org.postgresql.",
        "com.mysql.", "org.mariadb.", "oracle.", "com.microsoft.sqlserver.",
        "com.querydsl.", "org.jooq.", "org.mybatis.", "com.blazebit.",
        "com.fasterxml.", "tools.jackson.", "org.thymeleaf.", "org.attoparser.", "org.unbescape.", "ognl.",
        "org.mockito.", "org.assertj.", "io.restassured.", "net.bytebuddy.",
        "kotlin.", "kotlinx.", "groovy.", "org.codehaus.groovy.", "scala.", "reactor.", "io.netty.",
        "org.junit.", "org.testng.", "org.spockframework.", "spock.", "io.kotest.",
        "org.gradle.", "worker.org.gradle.", "com.intellij.", "org.eclipse."
    );

    private static final URL OWN_LOCATION = locationOf(CallSiteFinder.class);

    private static final ClassValue<Boolean> APPLICATION_CLASS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            return isApplicationClass(type);
        }
    };

    private CallSiteFinder() {
        throw new UnsupportedOperationException("Utility class");
    }

    /**
     * @return 안쪽 프레임부터 {@code " < "} 로 이은 자리. 애플리케이션 프레임이 없으면 {@code null}
     */
    static String find() {
        // 재귀는 깊이마다 스택이 달라진다. 같은 프레임을 한 번만 남겨야 단계마다 나간 조회가 묶인다.
        String callSite = STACK_WALKER.walk(frames -> frames
            // 줄 번호를 푸는 값이 비싸다. 클래스로 먼저 거른다.
            .filter(frame -> APPLICATION_CLASS.get(frame.getDeclaringClass()))
            // CGLIB, ByteBuddy, JDK 프록시처럼 실행 중에 만든 클래스에는 줄 번호가 없다.
            .filter(frame -> frame.getLineNumber() > 0)
            .map(CallSiteFinder::describe)
            .distinct()
            .collect(Collectors.joining(" < ")));
        return callSite.isEmpty() ? null : callSite;
    }

    private static String describe(StackWalker.StackFrame frame) {
        String className = frame.getClassName();
        return className.substring(className.lastIndexOf('.') + 1)
            + "." + enclosingMethodName(frame.getMethodName()) + ":" + frame.getLineNumber();
    }

    // 람다는 lambda$readsOwners$0 으로 컴파일된다. 읽는 사람이 찾을 이름은 readsOwners 다.
    private static String enclosingMethodName(String methodName) {
        return methodName.startsWith("lambda$")
            ? methodName.replaceAll("^lambda\\$(.+)\\$\\d+$", "$1")
            : methodName;
    }

    private static boolean isApplicationClass(Class<?> type) {
        URL location = locationOf(type);
        if (location != null) {
            if (sameLocation(location, OWN_LOCATION)) {
                return false;
            }
            // 빌드한 클래스는 디렉터리에서, 의존성은 jar 에서 로딩된다. 접두사가 라이브러리와 겹치는
            // org.springframework.samples 같은 프로젝트를 이것으로 가려낸다.
            if ("file".equals(location.getProtocol()) && location.getPath().endsWith("/")) {
                return true;
            }
        }
        return LIBRARY_PREFIXES.stream().noneMatch(type.getName()::startsWith);
    }

    // URL.equals 는 호스트 이름을 조회할 수 있어 문자열로 비교한다.
    private static boolean sameLocation(URL location, URL other) {
        return other != null && location.toExternalForm().equals(other.toExternalForm());
    }

    private static URL locationOf(Class<?> type) {
        CodeSource codeSource = type.getProtectionDomain().getCodeSource();
        return codeSource == null ? null : codeSource.getLocation();
    }

}
