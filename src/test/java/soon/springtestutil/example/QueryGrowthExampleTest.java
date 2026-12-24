package soon.springtestutil.example;

import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static soon.springtestutil.querycount.assertion.QueryGrowthAssertion.assertSelectsStayConstant;

// README 의 예제가 실제로 돌아가는지 검증한다. flush 와 clear 를 안 부르는 것은 의도다.
// 방금 저장한 엔티티가 메모리에 남아 N+1 을 가리는 것은 어서션이 직접 처리한다.
@DisplayName("데이터를 늘려 조회 수가 따라 느는지 보는 예제")
@SpringBootTest(classes = ExampleApplication.class, properties = "query-counter.enabled=true")
@Transactional
class QueryGrowthExampleTest {

    @Autowired
    MemberRepository memberRepository;

    @Autowired
    TeamRepository teamRepository;

    @Autowired
    EntityManager entityManager;

    // 팀을 공유하면 한 번만 읽혀 N+1 이 드러나지 않는다.
    private void saveMemberInOwnTeam(int index) {
        Team team = teamRepository.save(new Team("팀" + index));
        memberRepository.save(new Member("회원" + index, team));
    }

    @DisplayName("join fetch 로 팀을 함께 읽으면 회원이 늘어도 조회 수가 그대로라 통과한다")
    @Test
    void joinFetchStaysConstant() {
        assertSelectsStayConstant(
            i -> saveMemberInOwnTeam(i),
            () -> memberRepository.findAllWithTeam().forEach(member -> member.getTeam().getName()));
    }

    @DisplayName("팀을 지연 로딩으로 두면 회원이 느는 만큼 조회가 늘어 실패한다")
    @Test
    void lazyLoadingGrowsWithData() {
        assertThatThrownBy(() -> assertSelectsStayConstant(
            i -> saveMemberInOwnTeam(i),
            () -> memberRepository.findAllLazily().forEach(member -> member.getTeam().getName())))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("3 with 2 rows added, 10 with 9 rows added")
            .hasMessageContaining("2 -> 9 executions\n    at QueryGrowthExampleTest.lazyLoadingGrowsWithData:")
            .hasMessageContaining("from team");
    }

    @DisplayName("트랜잭션이 없는 테스트에서도 지연 로딩을 잡는다")
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void lazyLoadingGrowsWithoutTestTransaction() {
        try {
            assertThatThrownBy(() -> assertSelectsStayConstant(
                i -> saveMemberInOwnTeam(i),
                () -> memberRepository.findAllLazily()
                    .forEach(member -> teamRepository.findById(member.getTeam().getId()))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("3 with 2 rows added, 10 with 9 rows added");
        } finally {
            // 롤백할 트랜잭션이 없어 직접 지운다
            memberRepository.deleteAll();
            teamRepository.deleteAll();
        }
    }

    @DisplayName("페이지가 다 차서 count 쿼리가 한 번 더 나가는 것은 늘어난 것으로 보지 않는다")
    @ParameterizedTest
    @ValueSource(ints = {1, 2, 5, 9, 10})
    void pageCountQueryIsNotGrowth(int pageSize) {
        assertSelectsStayConstant(
            i -> saveMemberInOwnTeam(i),
            () -> memberRepository.findAll(PageRequest.of(0, pageSize)));
    }

    @DisplayName("페이지 조회에서도 지연 로딩이 데이터를 따라 늘면 실패한다")
    @Test
    void lazyLoadingInPageStillFails() {
        assertThatThrownBy(() -> assertSelectsStayConstant(
            i -> saveMemberInOwnTeam(i),
            () -> memberRepository.findAll(PageRequest.of(0, 5)).forEach(member -> member.getTeam().getName())))
            .isInstanceOf(AssertionError.class)
            .hasMessageContaining("[1] 2 -> 5 executions")
            .hasMessageContaining("[2] 0 -> 1 executions");
    }

    @DisplayName("비우기 전에 flush 하므로 아직 저장되지 않은 변경이 사라지지 않는다")
    @Test
    void pendingChangesSurvive() {
        // given - 이름을 바꾸고 flush 하지 않는다. INSERT 는 저장할 때 바로 나가 여기에 못 쓴다
        Team team = teamRepository.save(new Team("바꾸기 전"));
        ReflectionTestUtils.setField(team, "name", "바꾼 뒤");

        // when
        assertSelectsStayConstant(
            i -> saveMemberInOwnTeam(i),
            () -> memberRepository.findAllWithTeam());

        // then - 비워졌으므로 DB 에서 다시 읽힌다
        assertThat(entityManager.contains(team)).isFalse();
        assertThat(teamRepository.findById(team.getId()))
            .get()
            .extracting(Team::getName)
            .isEqualTo("바꾼 뒤");
    }

}
