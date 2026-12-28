package com.stonewu.fusion.service.supervision.phase5a;

import com.stonewu.fusion.service.supervision.ComplianceLexicon;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.AssetDeclaration;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Block;
import com.stonewu.fusion.dto.supervision.phase5a.Phase5aContracts.Compile;
import com.stonewu.fusion.entity.supervision.phase5a.EpisodeScriptIrEntity;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.check;
import static com.stonewu.fusion.service.supervision.phase5a.Phase5aOwnershipHelper.text;

final class ScriptPhysics {
    private static final int CHARS_PER_SECOND = 4;
    private static final int STATIC_LIMIT = 3;
    private static final Set<String> TYPES = Set.of("VISUAL_ACTION", "DIALOGUE", "INNER_OS",
            "VO_NARRATION", "CLIFFHANGER_HOOK");
    private static final Pattern ABSTRACT = Pattern.compile("内心|心里|心中|感到|觉得|思绪|意识到|深知|暗想|陷入沉思|后悔|绝望|焦虑|恐惧");
    private static final Pattern ACTION = Pattern.compile("推|拉|跑|冲|跳|滚|拔|刺|挥|握|攥|抬|转|皱|颤|抖|落|闪|撞|碎|裂|亮|倒|关|踢|跪|掷|掀|睁|闭|流泪|掏|扔|咬");
    private static final Pattern CONFLICT = Pattern.compile("住手|站住|放开|别动|不许|休想|不要|不准|不可能|救命|滚开|来不及|你敢|杀|还我|放下|交出|危险|快逃");

    private ScriptPhysics() {
    }

    record Assessment(List<String> violations, Map<Integer, String> codes, List<AssetDeclaration> draft) {
    }

    static String key(String type, String name) {
        return type + ":" + name.strip().toLowerCase(Locale.ROOT);
    }

    static int chars(String line) {
        return line == null ? 0 : (int) line.codePoints().filter(Character::isLetterOrDigit).count();
    }

    static void verify(ComplianceLexicon lexicon, long project, long episode, List<Block> blocks) {
        lexicon.require(project, "SCRIPT_IR", "EPISODE", episode, blocks);
    }

    static Assessment assess(Compile req, EpisodeScriptIrEntity ir, Set<String> existing) {
        check(req.targetDurationSec() != null && Double.isFinite(req.targetDurationSec())
                && req.targetDurationSec() > 0, "目标时长必须为有限正数");
        check(req.newCharacterBudgetMax() != null && req.newCharacterBudgetMax() >= 0
                && req.newSceneBudgetMax() != null && req.newSceneBudgetMax() >= 0
                && req.newPropBudgetMax() != null && req.newPropBudgetMax() >= 0, "资产上限必须为非负整数");
        check(req.blocks() != null && !req.blocks().isEmpty() && req.blocks().size() <= 500, "请填写 1 至 500 个剧本块");
        var assets = new LinkedHashMap<String, AssetDeclaration>();
        var codes = new LinkedHashMap<Integer, String>();
        var issues = new ArrayList<String>();
        boolean opening = false;
        int longest = 0;
        int streak = 0;
        int letters = 0;
        int elapsed = 0;
        Block last = null;
        int index = 0;
        for (Block b : req.blocks()) {
            index++;
            check(b != null && b.blockType() != null && TYPES.contains(b.blockType()), "剧本块类型无效");
            text(b.sceneCode(), 64, "场次编码");
            check(b.estimatedDurationMs() != null && b.estimatedDurationMs() >= 10 && b.estimatedDurationMs() <= 600000,
                    "每块时长应在 10 至 600000 毫秒之间");
            boolean dialogue = b.blockType().equals("DIALOGUE");
            boolean visual = b.blockType().equals("VISUAL_ACTION");
            boolean hook = b.blockType().equals("CLIFFHANGER_HOOK");
            check(!dialogue || b.speakerCharacterId() != null, "对白需要指定发言角色");
            if (hook) {
                text(b.cliffhangerRefCode(), 64, "悬念编码");
                check(b.cliffhangerPayoffEpisodeNo() != null && b.cliffhangerPayoffEpisodeNo() > 0, "请填写悬念兑现集号");
            } else {
                check(b.cliffhangerRefCode() == null && b.cliffhangerPayoffEpisodeNo() == null, "只有悬念块可指定兑现集号");
            }
            String line = Objects.toString(b.dialogueText(), "");
            String picture = Objects.toString(b.visualActionText(), "");
            check(line.length() <= 8000 && picture.length() <= 8000, "剧本块内容过长");
            check(visual || hook || chars(line) > 0, "请填写口播内容");
            boolean concrete = !picture.isBlank() && (!ABSTRACT.matcher(picture).find() || ACTION.matcher(picture).find());
            if (!concrete && (visual || hook || ABSTRACT.matcher(line + picture).find())) {
                codes.put(index, "UNSHOOTABLE_PROSE");
                issues.add("第 " + index + " 块需补充可见动作");
            }
            if (elapsed < 3000 && ((visual && concrete) || (dialogue && CONFLICT.matcher(line).find()))) {
                opening = true;
            }
            if (dialogue && !concrete) {
                streak = last != null && b.sceneCode().equals(last.sceneCode())
                        && b.speakerCharacterId().equals(last.speakerCharacterId()) ? streak + 1 : 1;
                longest = Math.max(longest, streak);
            } else {
                streak = 0;
            }
            last = b;
            elapsed += b.estimatedDurationMs();
            letters += chars(line);
            if (b.newAssetDeclarations() != null) {
                check(b.newAssetDeclarations().size() <= 100, "单个剧本块最多声明 100 项资产");
                for (var a : b.newAssetDeclarations()) {
                    check(a != null && a.type() != null && Set.of("character", "scene", "prop").contains(a.type()),
                            "资产类型仅支持角色、场景和道具");
                    text(a.name(), 128, "资产名");
                    String key = key(a.type(), a.name());
                    if (!existing.contains(key)) {
                        assets.putIfAbsent(key, a);
                    }
                }
            }
        }
        ir.setActualNewCharacterCount(count(assets, "character", "角色", req.newCharacterBudgetMax(), issues));
        ir.setActualNewSceneCount(count(assets, "scene", "场景", req.newSceneBudgetMax(), issues));
        ir.setActualNewPropCount(count(assets, "prop", "道具", req.newPropBudgetMax(), issues));
        ir.setTargetDurationSec(req.targetDurationSec());
        ir.setNewCharacterBudgetMax(req.newCharacterBudgetMax());
        ir.setNewSceneBudgetMax(req.newSceneBudgetMax());
        ir.setNewPropBudgetMax(req.newPropBudgetMax());
        ir.setTotalDialogueChars(letters);
        ir.setEstimatedSpeechSec((double) letters / CHARS_PER_SECOND);
        ir.setOpening3sHasVisualOrConflict(opening);
        ir.setMaxConsecutiveStaticDialogueBlocks(longest);
        ir.setUnshootableProseBlockCount(codes.size());
        if (!opening) {
            issues.add("请在前三秒加入可见动作或冲突对白");
        }
        if (longest > STATIC_LIMIT) {
            issues.add("同一角色连续对白超过三块，请穿插动作或切换场次");
        }
        if (ir.getEstimatedSpeechSec() > req.targetDurationSec()) {
            issues.add("口播超时，请按每秒四字精简台词");
        }
        if (elapsed / 1000.0 > req.targetDurationSec() || elapsed >= 100000000) {
            issues.add("分块总时长超出容量，请缩短动作或拆分分集");
        }
        ir.setGateStatus(issues.isEmpty() ? "PASSED" : "BLOCKED");
        return new Assessment(issues, codes, List.copyOf(assets.values()));
    }

    private static int count(Map<String, AssetDeclaration> assets, String type, String label, int max, List<String> issues) {
        int count = (int) assets.values().stream().filter(a -> type.equals(a.type())).count();
        if (count > max) {
            issues.add("新增" + label + "超出上限，请合并或复用 " + (count - max) + " 项");
        }
        return count;
    }
}
