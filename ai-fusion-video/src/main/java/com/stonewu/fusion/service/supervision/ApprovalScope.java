package com.stonewu.fusion.service.supervision;

public enum ApprovalScope {
    VISUAL_EVALUATION_INPUT, SHOT_SIGNOFF, TRIAGE, AUDIO_TABLE_READ, BUDGET_QUOTA, ROUTING_PLAN, NARRATIVE, LOOKDEV, EPISODE_CUT;

    static ApprovalScope of(String kind) {
        return switch (TargetKinds.normalize(kind)) {
            case TargetKinds.SHOT -> SHOT_SIGNOFF;
            case TargetKinds.SCRIPT, TargetKinds.SCRIPT_EPISODE, TargetKinds.SCRIPT_SCENE -> NARRATIVE;
            case TargetKinds.ASSET, TargetKinds.ASSET_ITEM -> LOOKDEV;
            case TargetKinds.STORYBOARD, TargetKinds.STORYBOARD_EPISODE, TargetKinds.STORYBOARD_SCENE -> EPISODE_CUT;
            default -> throw SupervisionException.invalid("请指定审批对象");
        };
    }
}
