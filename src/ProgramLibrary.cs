// SPDX-License-Identifier: MIT
using System;
using System.Collections.Generic;
using System.IO;

namespace Hnr {
public sealed class ProgramLibrary {
    public const int Capacity = 16;
    readonly IBackend backend;
    readonly Dictionary<string, ProgramDescriptor> programs = new(StringComparer.Ordinal);
    readonly SaveStore saves = new();
    readonly object gate = new();

    public ProgramLibrary(IBackend backend) {
        this.backend = backend ?? throw new ArgumentNullException(nameof(backend));
    }

    // The host supplies the stream and owns its lifetime. No guest paths are accepted.
    public InstalledProgram Import(Stream source) {
        ArgumentNullException.ThrowIfNull(source);
        using var image = new MemoryStream();
        var buffer = new byte[8192];
        while (true) {
            int remaining = (int)(Nro.MaxImage + 1 - image.Length);
            int count = source.Read(buffer, 0, Math.Min(buffer.Length, remaining));
            if (count == 0) break;
            if (image.Length + count > Nro.MaxImage) throw new Fault("SIZE");
            image.Write(buffer, 0, count);
        }
        ProgramDescriptor program = Nro.Parse(image.ToArray());
        lock (gate) {
            if (!programs.TryGetValue(program.Sha256, out var installed)) {
                if (programs.Count == Capacity) throw new Fault("LIBRARY_FULL");
                installed = program;
                programs.Add(program.Sha256, program);
            }
            return Bind(installed);
        }
    }

    public InstalledProgram[] List() {
        lock (gate) {
            var result = new List<InstalledProgram>(programs.Count);
            foreach (var program in programs.Values) result.Add(Bind(program));
            result.Sort((a, b) => StringComparer.Ordinal.Compare(a.Id, b.Id));
            return result.ToArray();
        }
    }

    InstalledProgram Bind(ProgramDescriptor program) => new(backend, program, saves);
}

// Capabilities are bound to this import. A caller cannot substitute another program's save scope.
public sealed class InstalledProgram {
    readonly IBackend backend;
    readonly ProgramDescriptor program;
    readonly SaveStore saves;

    internal InstalledProgram(IBackend backend, ProgramDescriptor program, SaveStore saves) {
        this.backend = backend;
        this.program = program;
        this.saves = saves;
    }

    public string Id => program.Sha256;
    public Session CreateSession() => backend.Create(program);
    public void WriteSave(string key, byte[] bytes) => saves.Write(Id, key, bytes);
    public byte[] ReadSave(string key) => saves.Read(Id, key);
}
}
