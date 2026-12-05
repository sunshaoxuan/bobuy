package com.bobbuy.model;

import jakarta.persistence.*;
import java.time.Instant;

@Entity @Table(name="bb_ai_system_settings")
public class AiSystemSettings {
 @Id public Integer id=1;
 public long revision;
 @Column(length=2048,nullable=false) public String endpoint="";
 @Column(length=255,nullable=false) public String model="";
 @Column(columnDefinition="text") public String encryptedApiKey;
 public String keyId;
 public Long updatedBy;
 public Instant updatedAt;
}
