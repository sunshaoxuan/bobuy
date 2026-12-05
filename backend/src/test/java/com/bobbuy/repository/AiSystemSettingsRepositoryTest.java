package com.bobbuy.repository;

import static org.junit.jupiter.api.Assertions.*;
import com.bobbuy.api.BobbuyApplication;
import com.bobbuy.model.AiSystemSettings;
import java.time.Instant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.test.context.ContextConfiguration;

@DataJpaTest(properties={"spring.flyway.enabled=false","spring.jpa.hibernate.ddl-auto=create-drop"})
@ContextConfiguration(classes = BobbuyApplication.class)
class AiSystemSettingsRepositoryTest {
 @Autowired AiSystemSettingsRepository repository;

 @Test void singletonReplaceAtomicallyAdvancesOnlyTheExpectedVersion(){
  var row=new AiSystemSettings();row.revision=3;repository.saveAndFlush(row);
  var updatedAt=Instant.parse("2026-12-05T12:34:56Z");

  assertEquals(1,repository.replace(3,"https://ai.example.test/v1","model-a",null,null,1000L,updatedAt));
  assertEquals(0,repository.replace(3,"https://stale.example.test/v1","stale",null,null,1001L,updatedAt.plusSeconds(1)));

  var saved=repository.findById(1).orElseThrow();
  assertAll(
   ()->assertEquals(4,saved.revision),
   ()->assertEquals("https://ai.example.test/v1",saved.endpoint),
   ()->assertEquals("model-a",saved.model),
   ()->assertEquals(1000L,saved.updatedBy),
   ()->assertEquals(updatedAt,saved.updatedAt));
 }
}
