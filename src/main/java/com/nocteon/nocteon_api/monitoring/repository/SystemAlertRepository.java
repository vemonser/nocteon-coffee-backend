package com.nocteon.nocteon_api.monitoring.repository;

import java.util.List;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import com.nocteon.nocteon_api.monitoring.entity.SystemAlert;

public interface SystemAlertRepository extends JpaRepository<SystemAlert, Long> {

    List<SystemAlert> findAllByOrderByCreatedAtDescIdDesc(Pageable pageable);
}
