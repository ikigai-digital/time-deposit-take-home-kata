package org.ikigaidigital.adapter.out.persistence;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.ikigaidigital.TimeDeposit;
import org.ikigaidigital.application.TimeDepositDetails;
import org.ikigaidigital.application.port.out.LoadTimeDepositsPort;
import org.ikigaidigital.application.port.out.UpdateTimeDepositsPort;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.function.Consumer;

@Repository
public class JpaTimeDepositRepository implements LoadTimeDepositsPort, UpdateTimeDepositsPort {
    private final EntityManager entityManager;

    public JpaTimeDepositRepository(EntityManager entityManager) {
        this.entityManager = entityManager;
    }

    @Override
    @Transactional(readOnly = true)
    public List<TimeDepositDetails> loadAll() {
        return entityManager.createQuery("""
                        select deposit from TimeDepositEntity deposit
                        left join fetch deposit.withdrawals
                        order by deposit.id
                        """, TimeDepositEntity.class)
                .getResultList().stream().map(TimeDepositEntity::toDetails).toList();
    }

    @Override
    @Transactional
    public void updateAll(Consumer<List<TimeDeposit>> update) {
        List<TimeDepositEntity> entities = entityManager.createQuery("""
                        select deposit from TimeDepositEntity deposit order by deposit.id
                        """, TimeDepositEntity.class)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        List<TimeDeposit> deposits = entities.stream().map(TimeDepositEntity::toDomain).toList();

        update.accept(deposits);

        for (int i = 0; i < entities.size(); i++) {
            entities.get(i).applyBalance(deposits.get(i));
        }
    }
}
