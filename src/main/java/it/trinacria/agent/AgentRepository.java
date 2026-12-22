package it.trinacria.agent;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface AgentRepository extends JpaRepository<Agent, Long> {
    List<Agent> findByStatus(Agent.Status status);

    List<Agent> findByUserIdAndStatusInOrderByIdDesc(long userId, Collection<Agent.Status> statuses);

    Optional<Agent> findByIdAndUserId(long id, long userId);
}
