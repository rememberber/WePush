import { type RunItemResult } from "@wepush-next/api-client";
import { Badge } from "@wepush-next/ui";
import { formatTime, runTone } from "./feature-shared";

const submissionLabels: Record<NonNullable<RunItemResult["submissionStatus"]>, string> = {
  VALIDATED: "试运行通过",
  ACCEPTED: "渠道受理",
  FAILED: "执行失败",
  UNKNOWN: "受理状态未知",
  UNSENT: "未发送",
  SKIPPED: "已跳过",
};

const deliveryLabels: Record<NonNullable<RunItemResult["deliveryStatus"]>, string> = {
  NOT_APPLICABLE: "不涉及送达",
  NOT_VERIFIED: "未验证送达",
  DELIVERED: "渠道回执：已送达",
  DELIVERY_FAILED: "渠道回执：送达失败",
  UNKNOWN: "送达状态未知",
};

/** Old Service versions lack delivery fields. Never infer final delivery from SUCCEEDED. */
export function RunItemDelivery({ result, dryRun }: { result: RunItemResult; dryRun: boolean }) {
  const submission = result.submissionStatus ?? (result.state === "SUCCEEDED"
    ? (dryRun ? "VALIDATED" : "ACCEPTED")
    : result.state);
  const delivery = result.deliveryStatus ?? (dryRun || result.state === "UNSENT" || result.state === "SKIPPED"
    ? "NOT_APPLICABLE" : result.state === "SUCCEEDED" ? "NOT_VERIFIED" : "UNKNOWN");
  return <span className="run-item-delivery">
    <Badge tone={runTone(result.state)}>{result.state}</Badge>
    <span>{submissionLabels[submission] ?? submission}</span>
    <small>{deliveryLabels[delivery] ?? "送达状态未知"}</small>
    {result.deliveryCheckedAt ? <small>回执核验：{formatTime(result.deliveryCheckedAt)}</small> : null}
    {result.receiptReference ? <small title={result.receiptReference}>回执编号：{result.receiptReference}</small> : null}
  </span>;
}
