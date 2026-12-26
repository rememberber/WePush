import { readFile, writeFile } from "node:fs/promises";
import { NtExecutable, NtExecutableResource } from "pe-library";
import { Data, Resource } from "resedit";

export function applyIconResources(binary, ico) {
  // Resource edits invalidate the original Electron signature. WePush's Windows distribution is unsigned.
  const executable = NtExecutable.from(binary, { ignoreCert: true });
  const resources = NtExecutableResource.from(executable);
  const icons = Data.IconFile.from(ico).icons.map((item) => item.data);
  if (!icons.length) throw new Error("Classic ICO contains no icon images");
  const groups = Resource.IconGroupEntry.fromEntries(resources.entries);
  const targets = groups.length ? groups : [{ id: 1, lang: 1033 }];
  for (const group of targets) {
    Resource.IconGroupEntry.replaceIconsForResource(resources.entries, group.id, group.lang, icons);
  }
  for (const version of Resource.VersionInfo.fromEntries(resources.entries)) {
    for (const language of version.getAllLanguagesForStringValues()) {
      version.setStringValues(language, {
        FileDescription: "WePush Next", ProductName: "WePush Next", OriginalFilename: "WePush Next.exe",
      });
    }
    version.outputToResourceEntries(resources.entries);
  }
  resources.outputResource(executable);
  return Buffer.from(executable.generate());
}

export async function applyWindowsBrand(exePath, iconPath) {
  const output = applyIconResources(await readFile(exePath), await readFile(iconPath));
  // Package build writes an intermediate distribution copy, not the installed Electron executable.
  await writeFile(exePath, output);
}
