import { MapPin, Users, Wrench } from "lucide-react";

export const assetOverviewTypes = [
  {
    key: "character",
    label: "角色",
    icon: Users,
    color: "text-blue-400",
    bg: "bg-blue-500/10",
    imageType: "avatar",
  },
  {
    key: "scene",
    label: "场景",
    icon: MapPin,
    color: "text-green-400",
    bg: "bg-green-500/10",
    imageType: "scene",
  },
  {
    key: "prop",
    label: "道具",
    icon: Wrench,
    color: "text-amber-400",
    bg: "bg-amber-500/10",
    imageType: "prop",
  },
] as const;

export function getOverviewAssetType(type: string) {
  return assetOverviewTypes.find((entry) => entry.key === type);
}
