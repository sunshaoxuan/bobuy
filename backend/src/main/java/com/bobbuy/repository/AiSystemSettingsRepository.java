package com.bobbuy.repository;

import com.bobbuy.model.AiSystemSettings;
import java.time.Instant;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface AiSystemSettingsRepository extends JpaRepository<AiSystemSettings,Integer> {
 @Modifying(clearAutomatically=true,flushAutomatically=true)
 @Query("update AiSystemSettings s set s.revision=s.revision+1,s.endpoint=:endpoint,s.model=:model,s.encryptedApiKey=:secret,s.keyId=:keyId,s.updatedBy=:actor,s.updatedAt=:updatedAt where s.id=1 and s.revision=:revision")
 int replace(@Param("revision") long revision,@Param("endpoint") String endpoint,@Param("model") String model,
   @Param("secret") String secret,@Param("keyId") String keyId,@Param("actor") Long actor,@Param("updatedAt") Instant updatedAt);
}
