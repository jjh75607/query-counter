package soon.springtestutil.querycount.datasource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.aop.framework.ProxyFactory;

import java.util.concurrent.FutureTask;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("쿼리를 부른 애플리케이션 코드의 자리 찾기")
class CallSiteFinderTest {

    static class Repository {

        String find() {
            return CallSiteFinder.find();
        }

    }

    @DisplayName("안쪽 프레임부터 적고 라이브러리와 테스트 러너의 프레임은 뺀다")
    @Test
    void findShouldListApplicationFramesFromInside() {
        // when
        String callSite = new Repository().find();

        // then
        assertThat(callSite).matches(
            "CallSiteFinderTest\\$Repository\\.find:\\d+"
                + " < CallSiteFinderTest\\.findShouldListApplicationFramesFromInside:\\d+");
    }

    @DisplayName("스프링이 만든 프록시를 거쳐도 프록시 프레임은 남지 않는다")
    @Test
    void findShouldSkipGeneratedProxyFrames() {
        // given - CGLIB 프록시는 대상 클래스와 같은 디렉터리에서 온 것으로 보인다
        ProxyFactory factory = new ProxyFactory(new Repository());
        factory.setProxyTargetClass(true);
        Repository proxy = (Repository) factory.getProxy();

        // when
        String callSite = proxy.find();

        // then
        assertThat(callSite).matches(
            "CallSiteFinderTest\\$Repository\\.find:\\d+"
                + " < CallSiteFinderTest\\.findShouldSkipGeneratedProxyFrames:\\d+");
    }

    @DisplayName("람다는 그것을 적은 메서드의 이름으로 적는다")
    @Test
    void findShouldNameLambdaAfterEnclosingMethod() {
        // given
        Supplier<String> lambda = () -> CallSiteFinder.find();

        // when
        String callSite = lambda.get();

        // then
        assertThat(callSite)
            .startsWith("CallSiteFinderTest.findShouldNameLambdaAfterEnclosingMethod:")
            .doesNotContain("lambda$");
    }

    @DisplayName("애플리케이션 프레임이 하나도 없으면 null 이다")
    @Test
    void findShouldReturnNullWithoutApplicationFrames() throws Exception {
        // given - 이 스레드의 스택에는 JDK 와 라이브러리 자신만 있다
        FutureTask<String> task = new FutureTask<>(CallSiteFinder::find);

        // when
        new Thread(task).start();

        // then
        assertThat(task.get()).isNull();
    }

}
