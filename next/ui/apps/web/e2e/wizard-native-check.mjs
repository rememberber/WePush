// Called by the native business regression after its isolated test assets have been created.
// The guard prevents a real send even if a future renderer regression skips confirmation.
import { expect } from "@playwright/test";
import assert from "node:assert/strict";

export async function checkNativePushWizard(page) {
  const pattern = "**/api/v1/workspaces/*/jobs/*/runs";
  let dryRequests = 0;
  let forbiddenRequests = 0;
  const guard = async (route) => {
    const request = route.request();
    if (request.method() === "POST") {
      if (request.postDataJSON()?.dryRun !== true) {
        forbiddenRequests++;
        await route.abort("blockedbyclient");
        return;
      }
      dryRequests++;
    }
    await route.continue();
  };
  await page.route(pattern, guard);
  try {
    await page.getByRole("navigation", { name: "主导航" }).getByRole("button", { name: "新建推送", exact: true }).click();
    await page.getByLabel("推送名称").fill("Portable QA guided job");
    await page.getByRole("button", { name: /HTTP wepush\.http/ }).click();
    await page.getByRole("button", { name: "下一步", exact: true }).click();
    const account = page.getByLabel("渠道账号");
    await expect(account).toBeVisible({ timeout: 15_000 });
    await account.selectOption({ label: "Portable QA HTTP" });
    await page.getByRole("button", { name: "下一步", exact: true }).click();
    const message = page.getByLabel("消息模板");
    await expect(message).toBeVisible({ timeout: 15_000 });
    await message.selectOption({ label: "Portable QA message · r1" });
    await page.getByRole("button", { name: "下一步", exact: true }).click();
    const audience = page.getByLabel("受众名单");
    await expect(audience).toBeVisible({ timeout: 15_000 });
    await audience.selectOption({ label: "Portable QA audience · 2 条" });
    await page.getByRole("button", { name: "下一步", exact: true }).click();
    await page.getByRole("button", { name: "开始模拟测试（Dry Run）" }).click();
    await expect(page.getByText("模拟测试通过", { exact: true })).toBeVisible({ timeout: 60_000 });
    await page.getByRole("button", { name: "进入正式发送确认" }).click();
    await expect(page.getByText("这一步将真正发送消息", { exact: true })).toBeVisible({ timeout: 15_000 });
    await expect(page.getByRole("button", { name: "确认并正式发送" })).toBeDisabled();
    await expect(page.getByLabel("我已核对消息内容和实际收件人，确认发出真实消息。")).not.toBeChecked();
    await expect(page.locator(".wizard-card")).toContainText("Portable QA audience · 2 条");
    await page.getByRole("button", { name: "取消正式发送" }).click();
    assert.equal(dryRequests, 1, "Wizard must create exactly one actual Dry Run");
    assert.equal(forbiddenRequests, 0, "Wizard must not attempt a real send without an explicit check and submit");
    console.log("Guided push: real packaged UI selected existing resources, completed two Dry Run items, obtained and cancelled actual Service confirmation; no real send");
  } finally {
    await page.unroute(pattern, guard);
  }
}
