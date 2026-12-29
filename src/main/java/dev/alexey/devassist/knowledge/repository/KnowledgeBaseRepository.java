package dev.alexey.devassist.knowledge.repository;

import dev.alexey.devassist.knowledge.entity.KnowledgeBase;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

public interface KnowledgeBaseRepository extends JpaRepository<KnowledgeBase, UUID> {
    @Query(value = "select * from knowledge_bases where id = :id for no key update nowait", nativeQuery = true)
    Optional<KnowledgeBase> lockForIngestion(UUID id);

    boolean existsByKey(String key);
}
