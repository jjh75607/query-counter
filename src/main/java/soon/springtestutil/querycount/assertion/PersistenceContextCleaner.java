package soon.springtestutil.querycount.assertion;

import jakarta.persistence.EntityManager;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.ClassUtils;

// 테스트 트랜잭션에서는 방금 저장한 엔티티가 메모리에 남아 지연 로딩이 DB 로 나가지 않는다.
// 비우지 않으면 N+1 이 있는 코드가 조용히 통과한다.
final class PersistenceContextCleaner {

    private static final boolean JPA_PRESENT = ClassUtils.isPresent(
        "org.springframework.orm.jpa.EntityManagerHolder",
        PersistenceContextCleaner.class.getClassLoader());

    private PersistenceContextCleaner() {
        throw new UnsupportedOperationException("Utility class");
    }

    // 트랜잭션이 없으면 호출마다 영속성 컨텍스트가 새로 만들어져 비울 것이 없다.
    static void flushAndClear() {
        if (JPA_PRESENT) {
            Jpa.flushAndClear();
        }
    }

    // JPA 타입은 여기에만 둔다. JPA 가 없는 프로젝트에서는 이 클래스가 로딩되지 않는다.
    private static final class Jpa {

        static void flushAndClear() {
            for (Object resource : TransactionSynchronizationManager.getResourceMap().values()) {
                if (resource instanceof EntityManagerHolder holder) {
                    flushAndClear(holder.getEntityManager());
                }
            }
        }

        private static void flushAndClear(EntityManager entityManager) {
            // 트랜잭션 밖에서 flush 를 부르면 TransactionRequiredException 이 난다.
            if (entityManager.isJoinedToTransaction()) {
                entityManager.flush();
            }
            entityManager.clear();
        }

    }

}
