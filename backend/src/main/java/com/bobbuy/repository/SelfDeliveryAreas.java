package com.bobbuy.repository;

import com.bobbuy.model.GeographicArea;
import java.util.List;
import java.util.Set;
import org.springframework.data.repository.Repository;

public interface SelfDeliveryAreas extends Repository<GeographicArea, String> {
    List<GeographicArea> findByNameInAndLevelOrderByCodeAsc(Set<String> names, int level);
}
