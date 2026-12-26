import { Writable } from "node:stream";
import { open, rename, rm, type FileHandle } from "node:fs/promises";

export class RotatingLog extends Writable {
  private file?: FileHandle;
  private bytes = 0;
  private readonly path: string;
  private readonly maximum: number;
  private readonly rotations: number;
  private readonly report: (error: Error) => void;
  constructor(path: string, maximum = 5 * 1024 * 1024, rotations = 3,
    report: (error: Error) => void = console.error) {
    super();
    this.path = path; this.maximum = maximum; this.rotations = rotations; this.report = report;
  }
  async initialize(): Promise<void> {
    this.file = await open(this.path, "a", 0o600);
    this.bytes = (await this.file.stat()).size;
  }
  private async rotate(): Promise<void> {
    await this.file?.close();
    this.file = undefined;
    await rm(this.path + "." + this.rotations, { force: true });
    for (let index = this.rotations - 1; index >= 1; index--)
      await rename(this.path + "." + index, this.path + "." + (index + 1)).catch((error: NodeJS.ErrnoException) => {
        if (error.code !== "ENOENT") throw error;
      });
    await rename(this.path, this.path + ".1");
    this.file = await open(this.path, "a", 0o600);
    this.bytes = 0;
  }
  override _write(chunk: Buffer, _encoding: BufferEncoding, callback: (error?: Error | null) => void): void {
    void (async () => {
      let offset = 0;
      while (offset < chunk.length) {
        if (!this.file) await this.initialize();
        if (this.bytes >= this.maximum) await this.rotate();
        const amount = Math.min(this.maximum - this.bytes, chunk.length - offset);
        const result = await this.file!.write(chunk, offset, amount, null);
        if (!result.bytesWritten) throw new Error("Service log write stalled");
        this.bytes += result.bytesWritten;
        offset += result.bytesWritten;
      }
    })().then(() => callback(), (error: Error) => {
      // Keep draining stderr/stdout even if storage is unavailable; a broken log
      // must not hang the Service due to an undrained child-process pipe.
      this.report(error);
      callback();
    });
  }
  override _final(callback: (error?: Error | null) => void): void {
    void (async () => { if (this.file) { await this.file.close(); this.file = undefined; } })()
      .then(() => callback(), (error: Error) => { this.report(error); callback(); });
  }
}
