package com.stonewu.fusion.service.supervision;

import com.stonewu.fusion.security.SecurityUtils;
import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.stonewu.fusion.entity.supervision.*;
import com.stonewu.fusion.mapper.supervision.*;
import com.stonewu.fusion.repository.resource.ResourceReadRepository;
import com.stonewu.fusion.service.canvas.*;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import com.stonewu.fusion.service.canvas.model.CanvasValueType;
import com.stonewu.fusion.service.supervision.kernel.ChargeLedgerService;
import com.stonewu.fusion.service.supervision.runtime.PrincipalScope;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
public class CompliancePolicyService {
    public static final String GB = "GB_45438_2025";
    public static final String LIVE = "SAMR_ORDER_117_LIVE_AI_HUMAN";
    public static final String DISCLAIMER = "内部双签不替代法定广告审查";
    private final ChargeLedgerService charges;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;
    private final ComplianceLexicon lexicon;
    private final ComplianceRulePackMapper packs;
    private final CommercialProfileMapper profiles;
    private final DeliverySnapshotMapper snapshots;
    private final ProjectComplianceRoleMapper roles;
    private final StoryboardMutationGateway gateway;
    private final TargetLeaseService leases;
    private final TargetGovernanceService governance;
    private final ResourceReadRepository resources;
    private final CanvasJson json;

    public enum Provenance {
        AI_GENERATED, LIVE_ACTION, HYBRID
    }

    public record Publication(ProductionProfile profile, String packCode, String domainCode, String roleCode,
                              String ruleGitCommitSha, LocalDate effectiveDate, String licenseCategory,
                              boolean commercialAd, JsonNode pageContext, String approvalMaterialDigest,
                              List<ComplianceLexicon.Rule> rules, Set<String> policyTags, Boolean badgeEnabled) {
    }

    public record Result<T>(T data, String legalDisclaimer, boolean autoPublishEnabled) {
        public Result(T data) {
            this(data, DISCLAIMER, false);
        }
    }

    static void human() {
        if (PrincipalScope.current() != null) {
            throw denied();
        }
    }

    static SupervisionException denied() {
        return new SupervisionException(403, "COMPLIANCE_FORBIDDEN", "仅限本项目获授权人员操作", Map.of());
    }

    private void owner(long project) {
        human();
        var actor = actors.current();
        var scope = access.requireProject(project, actor);
        boolean allowed = (scope.ownerType() == 1 && scope.ownerId() == actor.userId())
                || (scope.ownerType() == 2 && access.canManageProject(project, actor));
        if (!allowed) {
            throw denied();
        }
    }

    private boolean code(String value, int length) {
        return value != null && value.length() <= length && value.matches("[A-Za-z0-9_-]+");
    }

    private void validate(Publication p) {
        if (p.profile() == null || !code(p.packCode(), 64) || !code(p.domainCode(), 64)
                || !code(p.roleCode(), 48) || "SHOWRUNNER".equalsIgnoreCase(p.roleCode())
                || p.ruleGitCommitSha() == null || !p.ruleGitCommitSha().matches("[a-fA-F0-9]{40}")
                || p.approvalMaterialDigest() == null || !p.approvalMaterialDigest().matches("[a-fA-F0-9]{64}")
                || p.licenseCategory() == null || p.licenseCategory().isBlank() || p.licenseCategory().length() > 96
                || p.effectiveDate() == null || p.effectiveDate().isAfter(LocalDate.now())
                || p.pageContext() == null || !p.pageContext().isObject() || p.policyTags() == null
                || p.policyTags().stream().anyMatch(Objects::isNull) || p.rules() == null || p.rules().isEmpty()) {
            throw SupervisionException.invalid("请核对规则版本、适用范围、审查材料和生效日期");
        }
        for (String flag : List.of("purchaseLink", "explicitNoticeVerified", "publishDeclarationVerified",
                "liveAiHuman", "continuousNoticeVerified")) {
            if (p.pageContext().has(flag) && !p.pageContext().path(flag).isBoolean()) {
                throw SupervisionException.invalid("发布语境中的声明必须为布尔值");
            }
        }
        var codes = new HashSet<String>();
        for (var rule : p.rules()) {
            if (rule == null || !codes.add(rule.code()) || rule.compile().matcher("").find()) {
                throw SupervisionException.invalid("请移除重复规则和空匹配");
            }
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int publish(long project, Publication p) {
        charges.lockDispatch();
        owner(project);
        var pack = save(project, p);
        bind(project, pack, p.profile(), p.badgeEnabled());
        return pack.getVersion();
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int publishPlatform(Publication p) {
        charges.lockDispatch();
        human();
        SecurityUtils.requireCurrentUserId();
        if (SecurityUtils.getCurrentUserDetails().getAuthorities().stream()
                .noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()))) {
            throw denied();
        }
        var pack = save(null, p);
        for (var profile : profiles.selectList(Wrappers.<CommercialProfile>query().eq("platform_pack", true)
                .eq("pack_code", p.packCode()).eq("domain_code", p.domainCode()).orderByAsc("project_id"))) {
            invalidate(profile.getProjectId(), pack, "COMPLIANCE_RULE_PACK_UPGRADED");
        }
        return pack.getVersion();
    }

    public record Binding(String packCode, String domainCode, ProductionProfile profile, Boolean badgeEnabled) {
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public int bindPlatform(long project, Binding request) {
        charges.lockDispatch();
        owner(project);
        var pack = packs.selectOne(Wrappers.<ComplianceRulePack>query().isNull("project_id")
                .eq("pack_code", request.packCode()).eq("domain_code", request.domainCode()).eq("status", "ACTIVE"));
        if (pack == null || request.profile() == null) {
            throw SupervisionException.invalid("请选择有效的平台规则包和制作类型");
        }
        bind(project, pack, request.profile(), request.badgeEnabled());
        return pack.getVersion();
    }

    private ComplianceRulePack save(Long project, Publication p) {
        validate(p);
        var previous = packs.selectOne(Wrappers.<ComplianceRulePack>query()
                .eq(project != null, "project_id", project).isNull(project == null, "project_id")
                .eq("pack_code", p.packCode()).eq("domain_code", p.domainCode()).eq("status", "ACTIVE"));
        if (previous != null) {
            previous.setStatus("SUPERSEDED");
            packs.updateById(previous);
        }
        var pack = new ComplianceRulePack();
        pack.setProjectId(project);
        pack.setPackCode(p.packCode());
        pack.setDomainCode(p.domainCode());
        pack.setRoleCode(p.roleCode());
        pack.setRuleGitCommitSha(p.ruleGitCommitSha().toLowerCase(Locale.ROOT));
        pack.setLicenseCategory(p.licenseCategory());
        pack.setApprovalMaterialDigest(p.approvalMaterialDigest());
        pack.setEffectiveDate(p.effectiveDate());
        pack.setCommercialAd(p.commercialAd());
        pack.setPageContextJson(json.write(p.pageContext()));
        pack.setRulesJson(json.write(p.rules()));
        pack.setPolicyTagsJson(json.write(new TreeSet<>(p.policyTags())));
        pack.setVersion(previous == null ? 1 : previous.getVersion() + 1);
        pack.setStatus("ACTIVE");
        packs.insert(pack);
        return pack;
    }

    private void bind(long project, ComplianceRulePack pack, ProductionProfile profile, Boolean badge) {
        var config = lexicon.profile(project);
        if (config == null) {
            config = new CommercialProfile();
            config.setProjectId(project);
        }
        config.setPackCode(pack.getPackCode());
        config.setDomainCode(pack.getDomainCode());
        config.setProductionProfile(profile.name());
        config.setPlatformPack(pack.getProjectId() == null);
        config.setBadgeEnabled(badge == null ? profile == ProductionProfile.COMMERCIAL_SHORT : badge);
        if (config.getId() == null) {
            profiles.insert(config);
        } else {
            profiles.updateById(config);
        }
        invalidate(project, pack, "COMPLIANCE_RULE_PACK_UPGRADED");
    }

    private void invalidate(long project, ComplianceRulePack pack, String reason) {
        for (var row : snapshots.selectList(Wrappers.<DeliverySnapshot>query().eq("project_id", project)
                .in("status", "FROZEN", "DELIVERED").orderByAsc("id").last("FOR UPDATE"))) {
            lexicon.scan(project, pack, "UPGRADE", "SNAPSHOT", row.getId(), lexicon.copy(row));
            row.setStatus("INVALIDATED");
            row.setInvalidationReason(reason);
            snapshots.updateById(row);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void assign(long project, long user, boolean enabled) {
        charges.lockDispatch();
        owner(project);
        var pack = lexicon.active(project);
        if (pack == null) {
            throw SupervisionException.invalid("请先发布规则包");
        }
        var query = Wrappers.<ProjectComplianceRole>query().eq("project_id", project).eq("user_id", user)
                .eq("role_code", pack.getRoleCode()).eq("domain_code", pack.getDomainCode());
        if (!enabled) {
            if (roles.delete(query) > 0) {
                invalidate(project, pack, "COMPLIANCE_ROLE_REVOKED");
            }
        } else if (!roles.exists(query)) {
            access.requireProject(project, new CanvasActor(user, null));
            var role = new ProjectComplianceRole();
            role.setProjectId(project);
            role.setUserId(user);
            role.setRoleCode(pack.getRoleCode());
            role.setDomainCode(pack.getDomainCode());
            roles.insert(role);
        }
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public void register(long project, long shot, Provenance type) {
        charges.lockDispatch();
        owner(project);
        var current = resources.require(CanvasValueType.SHOT, shot, false);
        if (!Objects.equals(current.projectId(), project)) {
            throw denied();
        }
        gateway.lockContent(project, shot);
        leases.requireWriteAllowed(project, TargetKinds.SHOT, shot, null);
        governance.requireWritable(project, TargetKinds.SHOT, shot, false, false, null, false);
        gateway.revise(project, shot, current.version(), Map.of("provenance_type", type.name()),
                SecurityUtils.requireCurrentUserId());
    }
}
