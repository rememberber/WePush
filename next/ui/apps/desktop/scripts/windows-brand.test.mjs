import test from "node:test";
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { NtExecutable, NtExecutableResource } from "pe-library";
import { Data, Resource } from "resedit";
import { applyIconResources } from "./windows-brand.mjs";

test("embeds the exact Classic icon into all existing Windows resource groups, preserving resource IDs and languages", async () => {
  const ico = await readFile(new URL("../../../../../assets/windows/WePush.ico", import.meta.url));
  const expected = Data.IconFile.from(ico).icons.map((i) => i.data);
  const input = NtExecutable.createEmpty(false, false);
  const resources = NtExecutableResource.from(input);
  for (const [id, lang] of [[101, 1033], [102, 2052]]) {
    Resource.IconGroupEntry.replaceIconsForResource(resources.entries, id, lang, expected);
  }
  const version = Resource.VersionInfo.create(1033, {}, []);
  const language = { lang: 1033, codepage: 1200 };
  version.setStringValues(language, { ProductName: "Electron", FileDescription: "Electron", CompanyName: "Original company" });
  version.outputToResourceEntries(resources.entries);
  resources.outputResource(input);
  const output = NtExecutableResource.from(NtExecutable.from(applyIconResources(input.generate(), ico)));
  const groups = Resource.IconGroupEntry.fromEntries(output.entries);
  assert.equal(groups.length, 2);
  for (const [id, lang] of [[101, 1033], [102, 2052]]) {
    const group = groups.find(g => g.id === id && g.lang === lang);
    assert.ok(group);
    assert.equal(group.icons.length, expected.length);
    assert.equal(group.getIconItemsFromEntries(output.entries).length, expected.length);
  }
  const values = Resource.VersionInfo.fromEntries(output.entries)[0].getStringValues(language);
  assert.equal(values.ProductName, "WePush Next");
  assert.equal(values.CompanyName, "Original company");
});
