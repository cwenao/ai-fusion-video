package com.stonewu.fusion.service.supervision;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import com.fasterxml.jackson.annotation.JsonIgnore;
import com.stonewu.fusion.entity.project.Project;
import com.stonewu.fusion.entity.supervision.ComplianceAuditLog;
import com.stonewu.fusion.entity.supervision.ComplianceRulePack;
import com.stonewu.fusion.entity.supervision.ProjectComplianceRole;
import com.stonewu.fusion.mapper.project.ProjectMapper;
import com.stonewu.fusion.mapper.project.ProjectMapper.FoodVeto;
import com.stonewu.fusion.mapper.project.ProjectMapper.ReviewInput;
import com.stonewu.fusion.mapper.supervision.ComplianceAuditLogMapper;
import com.stonewu.fusion.mapper.supervision.ProjectComplianceRoleMapper;
import com.stonewu.fusion.repository.canvas.CanvasAccessRepository;
import com.stonewu.fusion.service.canvas.CanvasAccessPolicy;
import com.stonewu.fusion.service.canvas.CanvasActorResolver;
import com.stonewu.fusion.service.canvas.CanvasJson;
import com.stonewu.fusion.service.canvas.model.CanvasActor;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.annotation.Transactional;

import java.text.Normalizer;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

import static com.stonewu.fusion.service.supervision.CompliancePolicyService.*;

/** 与正文同事务单向升域。撤去字词、替换规则包或修改普通项目属性均不能撤销复签。 */
@Service
@RequiredArgsConstructor
public class HealthReviewBoundary {
    private static final String ROLE = "BIOFOOD_CSO";
    private static final String CHECKPOINT = "PROJECT_COMPLIANCE";
    private static final List<String> TERMS = List.of("健康", "医疗", "降糖", "降血糖", "降压", "降血压",
            "降脂", "降血脂", "治疗", "治愈", "根治", "抗癌", "防癌", "药效", "临床疗效", "保健功效",
            "替代药物", "滋补疗效", "调理内分泌", "保健食品", "包治百病", "疗效", "替代用药",
            "药食", "食药", "功效", "疾病", "药品", "药物", "医治", "食疗", "中药", "保健品", "糖尿病",
            "高血压", "预防癌症", "增强免疫力", "提高免疫力", "改善睡眠", "违禁词", "无副作用", "特效药");
    private final ProjectMapper projects;
    private final PlatformTransactionManager transactions;
    private final ComplianceLexicon lexicon;
    private final CanvasJson json;
    private final ComplianceAuditLogMapper logs;
    private final ProjectComplianceRoleMapper roles;
    private final CanvasAccessRepository members;
    private final CanvasAccessPolicy access;
    private final CanvasActorResolver actors;

    @Value("${fusion.extra-health-terms:}")
    private String extra;

    public enum Track {
        SOLO_CREATOR, ENTERPRISE_COMPLIANCE
    }

    public enum Ruling {
        VETO, CLEAR
    }

    public record Decision(Ruling decision, Integer targetVersion, String dependencyDigest) {
    }

    private record SignedDecision(Decision decision, String contentDigest, String vetoKey) {
    }

    public record Binding(int targetVersion, String contentDigest) {
    }

    public record Escalation(String timestamp, String source, List<String> matchedTerms, String evidenceDigest) {
    }

    public record Status(Track complianceTrack, boolean autoEscalated, Escalation escalation,
                         boolean csoVetoActive, String csoStatus, int targetVersion, String dependencyDigest,
                         Decision boundDecision, Long reviewer, List<String> requiredGates,
                         String contentDigest, @JsonIgnore FoodVeto latestVeto, boolean rulePackMissing) {
        boolean officerPending() {
            return csoVetoActive || (autoEscalated || latestVeto != null) && !"CLEAR".equals(csoStatus);
        }

        void requireApproval(Long signer) {
            if (officerPending() || reviewer != null && reviewer.equals(signer)) {
                throw new ReviewRequired();
            }
            if (rulePackMissing) {
                throw new SupervisionException(409, "COMPLIANCE_RULE_PACK_REQUIRED",
                        "请先为项目配置合规规则包", Map.of());
            }
        }
    }

    private static String normalize(String text) {
        StringBuilder result = new StringBuilder(text.length());
        Normalizer.normalize(text, Normalizer.Form.NFKC).codePoints().forEach(cp -> {
            if (Character.isLetterOrDigit(cp)
                    || Character.getType(cp) == Character.COMBINING_SPACING_MARK
                    || Character.getType(cp) == Character.ENCLOSING_MARK
                    || Character.getType(cp) == Character.LETTER_NUMBER || Character.getType(cp) == Character.OTHER_NUMBER) {
                result.appendCodePoint(simplified(cp));
            }
        });
        return result.toString();
    }

    private static int simplified(int cp) {
        return switch (cp) {
            case '醫' -> '医';
            case '療' -> '疗';
            case '藥', '薬', '葯' -> '药';
            case '醣' -> '糖';
            case '牀' -> '床';
            case '維' -> '维';
            case '質' -> '质';
            case '髙' -> '高';
            case '顏', '顔' -> '颜';
            case '壓', '圧' -> '压';
            case '癒' -> '愈';
            case '臨' -> '临';
            case '調' -> '调';
            case '補' -> '补';
            case '預' -> '预';
            case '強', '彊' -> '强';
            case '違' -> '违';
            case '詞' -> '词';
            case '無' -> '无';
            case '內' -> '内';
            case '効', '傚' -> '效';
            case '癥' -> '症';
            case '體', '躰' -> '体';
            case '衛', '衞' -> '卫';
            case '養' -> '养';
            case '劑', '剤' -> '剂';
            case '處', '処' -> '处';
            case '氣', '気' -> '气';
            case '營', '営' -> '营';
            case '護' -> '护';
            case '臟', '臓', '髒' -> '脏';
            case '腸' -> '肠';
            case '濕', '溼' -> '湿';
            case '復', '複' -> '复';
            case '證', '証' -> '证';
            case '廣', '広' -> '广';
            case '稱' -> '称';
            case '產', '産' -> '产';
            case '標' -> '标';
            case '準' -> '准';
            case '減' -> '减';
            case '纖', '繊', '縴' -> '纤';
            case '齡', '齢' -> '龄';
            case '鬱' -> '郁';
            case '脫' -> '脱';
            case '髮', '髪', '發', '発' -> '发';
            case '専', '專' -> '专';
            case '増' -> '增';
            default -> cp;
        };
    }

    static List<String> terms(String text, String extra) {
        String normalized = normalize(text);
        return Stream.concat(TERMS.stream(), Arrays.stream(extra.split("[,，]")).map(HealthReviewBoundary::normalize))
                .filter(term -> !term.isEmpty() && normalized.contains(term)).distinct().toList();
    }

    static boolean matches(String text, String extra) {
        return !terms(text, extra).isEmpty();
    }

    public void observe(long project, String source, Object value) {
        var hits = terms(json.write(value), extra);
        if (!hits.isEmpty()) {
            mark(project, new Escalation(Instant.now().toString(), source, hits, json.hash(value)));
        }
    }

    private void mark(long project, Escalation evidence) {
        int changed = projects.update(null, Wrappers.<Project>lambdaUpdate().eq(Project::getId, project)
                .and(q -> q.isNull(Project::getHealthReviewRequired).or().eq(Project::getHealthReviewRequired, false))
                .set(Project::getHealthReviewRequired, true));
        if (changed == 1) {
            append(project, "ESCALATION", project, evidence, false);
        }
    }

    private void append(long project, String kind, long actor, Object value, boolean blocked) {
        var row = new ComplianceAuditLog();
        row.setProjectId(project);
        row.setPackCode(CHECKPOINT);
        row.setRuleGitCommitSha(json.hash(TERMS).substring(0, 40));
        row.setPackVersion(1);
        row.setCheckpoint(CHECKPOINT);
        row.setTargetKind(kind);
        row.setTargetId(actor);
        row.setLineIdx(0);
        row.setVerbatimText(json.write(value));
        row.setBlocked(blocked);
        logs.insert(row);
    }

    private ComplianceAuditLog last(long project, String kind) {
        return logs.selectOne(Wrappers.<ComplianceAuditLog>lambdaQuery().eq(ComplianceAuditLog::getProjectId, project)
                .eq(ComplianceAuditLog::getCheckpoint, CHECKPOINT).eq(ComplianceAuditLog::getTargetKind, kind)
                .orderByDesc(ComplianceAuditLog::getId).last("LIMIT 1"));
    }

    private boolean officer(long project, long user, ComplianceRulePack pack) {
        return pack != null && ROLE.equals(pack.getRoleCode())
                && Set.of("food", "health", "biofood").contains(pack.getDomainCode().toLowerCase(Locale.ROOT))
                && members.userEnabled(user) && members.project(project, new CanvasActor(user, null)).isPresent()
                && roles.exists(Wrappers.<ProjectComplianceRole>query().eq("project_id", project).eq("user_id", user)
                .eq("role_code", ROLE).eq("domain_code", pack.getDomainCode()));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Status status(long project) {
        access.requireProject(project, actors.current());
        return inspect(project, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Status switchTrack(long project, Track track) {
        human();
        var actor = actors.current();
        SupervisionApproval.requireManager(access.canManageProject(project, actor));
        var current = inspect(project, true);
        if (track == null) {
            throw SupervisionException.invalid("请选择合规模式");
        }
        // CLEAR 只解除本次否决，不能抹去项目已有的复签义务。
        if (track == Track.SOLO_CREATOR
                && (current.latestVeto() != null || current.autoEscalated() || lexicon.active(project) != null)) {
            throw new SupervisionException(409, "COMPLIANCE_DOWNGRADE_FORBIDDEN", "该项目须保留企业合规流程", Map.of());
        }
        if (current.complianceTrack() != track) {
            append(project, "TRACK", actor.userId(), track, false);
        }
        return inspect(project, true);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public Status decide(long project, Decision input) {
        human();
        var actor = actors.current();
        access.requireProject(project, actor);
        var current = inspect(project, true);
        if (!officer(project, actor.userId(), lexicon.active(project))) {
            throw denied();
        }
        if (input.decision() == null || !current.autoEscalated() && current.latestVeto() == null) {
            throw SupervisionException.invalid("请核对合规事项和裁决");
        }
        if (!Objects.equals(input.targetVersion(), current.targetVersion()) || !current.dependencyDigest().equals(input.dependencyDigest())) {
            throw new DeliverySnapshotService.Stale();
        }
        var veto = current.latestVeto();
        if (input.decision() == Ruling.CLEAR && veto != null
                && (veto.contentDigest() == null || current.contentDigest().equals(veto.contentDigest()))) {
            throw new ReviewRequired();
        }
        var signed = new SignedDecision(input, current.contentDigest(), veto == null ? null : veto.vetoKey());
        append(project, ROLE, actor.userId(), signed, input.decision() == Ruling.VETO);
        return inspect(project, true);
    }

    Status readOnly(long project) {
        return inspect(project, false);
    }

    private void persistCommittedMatch(long project, Escalation match) {
        mark(project, match);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status != STATUS_ROLLED_BACK) {
                    return;
                }
                var tx = new TransactionTemplate(transactions);
                tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
                tx.executeWithoutResult(result -> {
                    // 外层项目行锁已释放。正文复扫只认已提交数据，交付输入本身即为送审证据。
                    if (projects.lockActive(project) != null && ("DELIVERY".equals(match.source())
                            || projects.reviewInputs(project).stream()
                            .anyMatch(input -> json.hash(input.payload()).equals(match.evidenceDigest())))) {
                        mark(project, match);
                    }
                });
            }
        });
    }

    private Status inspect(long project, boolean record) {
        if (record && projects.lockActive(project) == null) {
            throw SupervisionException.notFound("项目不存在");
        }
        var row = projects.selectById(project);
        if (row == null) {
            throw SupervisionException.notFound("项目不存在");
        }
        var inputs = projects.reviewInputs(project);
        var pack = lexicon.active(project);
        var veto = projects.latestFoodVeto(project);
        boolean required = Boolean.TRUE.equals(row.getHealthReviewRequired());
        if (!required) {
            for (var input : inputs) {
                var hits = terms(input.payload(), extra);
                if (!hits.isEmpty()) {
                    required = true;
                    if (record) {
                        persistCommittedMatch(project, new Escalation(Instant.now().toString(), "RECHECK", hits, json.hash(input.payload())));
                    }
                    break;
                }
            }
        }
        var evidence = last(project, "ESCALATION");
        required |= evidence != null;
        var explicit = last(project, "TRACK");
        var prior = last(project, ROLE);
        var signed = prior == null ? null : json.read(prior.getVerbatimText(), SignedDecision.class);
        var bound = signed == null ? null : signed.decision();
        var contentDigest = json.hash(inputs.stream().map(ReviewInput::payload).toList());
        var digest = json.hash(Arrays.asList(project, inputs, pack));
        boolean valid = bound != null && bound.decision() == Ruling.CLEAR && row.getVersion().equals(bound.targetVersion())
                && digest.equals(bound.dependencyDigest()) && officer(project, prior.getTargetId(), pack);
        boolean active = veto != null && (signed == null || bound.decision() != Ruling.CLEAR
                || !veto.vetoKey().equals(signed.vetoKey()) || contentDigest.equals(veto.contentDigest()));
        boolean enterprise = required || veto != null || pack != null || explicit != null
                && json.read(explicit.getVerbatimText(), Track.class) == Track.ENTERPRISE_COMPLIANCE;
        boolean reviewNeeded = required || veto != null;
        String state = active ? "VETO" : !reviewNeeded ? "NOT_REQUIRED" : valid ? "CLEAR" : bound == null ? "PENDING" : "STALE";
        return new Status(enterprise ? Track.ENTERPRISE_COMPLIANCE : Track.SOLO_CREATOR, required,
                evidence == null ? null : json.read(evidence.getVerbatimText(), Escalation.class), active,
                state, row.getVersion(), digest, bound, prior == null ? null : prior.getTargetId(),
                reviewNeeded ? List.of("SHOWRUNNER", ROLE) : enterprise ? List.of("SHOWRUNNER", "COMPLIANCE")
                        : List.of("SHOWRUNNER"), contentDigest, veto, enterprise && pack == null);
    }

    static final class ReviewRequired extends SupervisionException {
        ReviewRequired() {
            super(409, "DELIVERY_QC_BLOCKED", "请按当前版本完成大健康合规复签", Map.of("requiredRole", ROLE));
        }
    }

    @Transactional
    public void requireApproval(long project, Long signer) {
        inspect(project, true).requireApproval(signer);
    }

    @Transactional(noRollbackFor = SupervisionException.class)
    public Binding requireBinding(long project, Object cut, boolean record) {
        var status = inspect(project, record);
        if (!status.autoEscalated()) {
            var hits = terms(json.write(cut), extra);
            if (!hits.isEmpty()) {
                if (record) {
                    persistCommittedMatch(project, new Escalation(Instant.now().toString(), "DELIVERY", hits, json.hash(cut)));
                }
                throw new ReviewRequired();
            }
        }
        status.requireApproval(null);
        return new Binding(status.targetVersion(), status.contentDigest());
    }
}
