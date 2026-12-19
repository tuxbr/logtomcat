package br.isgh.logtomcat.audit;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

public interface AdminAuditRepository extends JpaRepository<AdminAuditEvent, Long>, JpaSpecificationExecutor<AdminAuditEvent> {}
