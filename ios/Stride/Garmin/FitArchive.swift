import Compression
import Foundation

/// Takes the FIT file out of Garmin's activity download, a ZIP archive, as Android's `OkHttpGarminClient.unzipFit`.
///
/// Platform I/O only: it finds the first `.fit` entry through the ZIP central directory (so archives written with
/// data descriptors work), inflates it with the Compression framework and checks its CRC-32. A corrupt, truncated
/// or ZIP64 archive, an entry inflating past the cap, or an archive without a `.fit` entry is a
/// ``GarminError/parse(reason:)``, never a crash. Decoding the FIT file itself is ``FitParser``'s job (IOS-031).
enum FitArchive {
    /// The largest inflated FIT file accepted: a multi-hour run is a few MB, so anything bigger is hostile.
    static let maxFitBytes = 50 * 1_024 * 1_024

    static let tooLarge = GarminError.parse(reason: "FIT file too large")
    static let noFitEntry = GarminError.parse(reason: "download contained no .fit file")
    static let corrupt = GarminError.parse(reason: "corrupt zip")

    private static let endOfCentralDirectory: UInt32 = 0x0605_4b50
    private static let centralEntry: UInt32 = 0x0201_4b50
    private static let localHeader: UInt32 = 0x0403_4b50
    private static let stored = 0
    private static let deflated = 8

    /// The most `.fit` entries read from one archive the runner imports (IOS-034).
    static let maxFitFiles = 500

    /// The FIT files of an archive.
    struct Files: Equatable, Sendable {
        /// The `.fit` entries read, in archive order.
        var files: [Data]
        /// True when the archive holds more `.fit` entries than were read: the rest are left out (#933).
        var truncated = false
    }

    /// The first `.fit` entry of `data`, or `data` itself when it already is a FIT file (`.FIT` at byte 8).
    static func fitFile(from data: Data, maxBytes: Int = maxFitBytes) -> Result<Data, GarminError> {
        fitFiles(from: data, maxBytes: maxBytes, maxFiles: 1).map { $0.files[0] }
    }

    /// Every `.fit` entry of `data` in archive order (at most `maxFiles`, flagging any left out), or `data` itself
    /// when it already is a FIT file: a ZIP of FIT files exported from a watch or Garmin Connect (IOS-034). Fails as a
    /// whole on a corrupt entry.
    static func fitFiles(from data: Data, maxBytes: Int = maxFitBytes, maxFiles: Int = maxFitFiles)
        -> Result<Files, GarminError>
    {
        let bytes = [UInt8](data)
        if isFit(bytes) {
            return bytes.count > maxBytes ? .failure(tooLarge) : .success(Files(files: [data]))
        }
        guard let found = fitEntries(bytes, limit: maxFiles) else { return .failure(corrupt) }
        if found.entries.isEmpty { return .failure(noFitEntry) }
        var files: [Data] = []
        for entry in found.entries {
            switch inflate(bytes, entry, maxBytes: maxBytes) {
            case .failure(let error):
                return .failure(error)
            case .success(let fit):
                files.append(fit)
            }
        }
        return .success(Files(files: files, truncated: found.truncated))
    }

    /// True when `bytes` is a FIT file: the `.FIT` signature at byte 8 of its header.
    static func isFit(_ bytes: [UInt8]) -> Bool {
        bytes.count >= 12 && bytes[8..<12].elementsEqual(Array(".FIT".utf8))
    }

    private struct Entry {
        let method: Int
        let crc: UInt32
        let compressedSize: Int
        let size: Int
        let dataStart: Int
    }

    /// Walks the central directory to its `.fit` entries, at most `limit`, and whether more were left out. Nil when
    /// the archive structure is unreadable.
    private static func fitEntries(_ bytes: [UInt8], limit: Int) -> (entries: [Entry], truncated: Bool)? {
        guard let end = endRecord(bytes) else { return nil }
        guard let count = bytes.u16(end + 10), let offset = bytes.u32(end + 16) else { return nil }
        var cursor = Int(offset)
        var entries: [Entry] = []
        for _ in 0..<count {
            guard
                bytes.u32(cursor) == centralEntry,
                let method = bytes.u16(cursor + 10),
                let crc = bytes.u32(cursor + 16),
                let compressedSize = bytes.u32(cursor + 20),
                let size = bytes.u32(cursor + 24),
                let nameLength = bytes.u16(cursor + 28),
                let extraLength = bytes.u16(cursor + 30),
                let commentLength = bytes.u16(cursor + 32),
                let localOffset = bytes.u32(cursor + 42),
                cursor + 46 + nameLength <= bytes.count
            else { return nil }
            // A name that is not UTF-8 is not a `.fit` entry.
            let name = String(bytes: bytes[(cursor + 46)..<(cursor + 46 + nameLength)], encoding: .utf8) ?? ""
            cursor += 46 + nameLength + extraLength + commentLength
            guard !name.hasSuffix("/"), name.lowercased().hasSuffix(".fit"), !isAppleDouble(name) else { continue }
            // One `.fit` entry past the limit: the rest of the archive is left out, and the caller is told (#933).
            if entries.count >= limit { return (entries, true) }
            // ZIP64 marks its sizes and offsets 0xFFFFFFFF; Garmin's downloads never need it.
            guard compressedSize != UInt32.max, size != UInt32.max, localOffset != UInt32.max else { return nil }
            let local = Int(localOffset)
            guard
                bytes.u32(local) == localHeader,
                let localName = bytes.u16(local + 26),
                let localExtra = bytes.u16(local + 28)
            else { return nil }
            entries.append(
                Entry(
                    method: method, crc: crc, compressedSize: Int(compressedSize), size: Int(size),
                    dataStart: local + 30 + localName + localExtra))
        }
        return (entries, false)
    }

    /// Whether `name` is an AppleDouble file macOS adds to a ZIP it makes (`__MACOSX/._run.fit`): the metadata of a
    /// file, not a FIT file (#933).
    static func isAppleDouble(_ name: String) -> Bool {
        let file = name.split(separator: "/").last ?? ""
        return name.hasPrefix("__MACOSX/") || file.hasPrefix("._")
    }

    /// The end-of-central-directory record: 22 bytes plus a comment of up to 65,535 bytes at the end of the archive.
    private static func endRecord(_ bytes: [UInt8]) -> Int? {
        guard bytes.count >= 22 else { return nil }
        let last = bytes.count - 22
        let first = max(0, last - 65_535)
        return stride(from: last, through: first, by: -1).first { bytes.u32($0) == endOfCentralDirectory }
    }

    private static func inflate(_ bytes: [UInt8], _ entry: Entry, maxBytes: Int) -> Result<Data, GarminError> {
        if entry.size > maxBytes { return .failure(tooLarge) }
        let dataEnd = entry.dataStart + entry.compressedSize
        guard entry.dataStart <= dataEnd, dataEnd <= bytes.count else { return .failure(corrupt) }
        let compressed = Array(bytes[entry.dataStart..<dataEnd])
        let output: [UInt8]
        switch entry.method {
        case stored:
            output = compressed
        case deflated:
            // One byte of headroom: an entry that inflates past its declared size is corrupt, not truncated.
            let capacity = entry.size + 1
            var buffer = [UInt8](repeating: 0, count: capacity)
            let written =
                compressed.isEmpty
                ? 0 : compression_decode_buffer(&buffer, capacity, compressed, compressed.count, nil, COMPRESSION_ZLIB)
            output = Array(buffer.prefix(written))
        default:
            return .failure(corrupt)
        }
        guard output.count == entry.size, CRC32.checksum(output) == entry.crc else { return .failure(corrupt) }
        return .success(Data(output))
    }
}

/// The ZIP CRC-32 (IEEE 802.3, reflected), to check an inflated entry against its archive.
enum CRC32 {
    private static let table: [UInt32] = (0..<256).map { index in
        var crc = UInt32(index)
        for _ in 0..<8 {
            crc = crc & 1 == 1 ? 0xEDB8_8320 ^ (crc >> 1) : crc >> 1
        }
        return crc
    }

    static func checksum(_ bytes: [UInt8]) -> UInt32 {
        var crc: UInt32 = 0xFFFF_FFFF
        for byte in bytes {
            crc = table[Int((crc ^ UInt32(byte)) & 0xFF)] ^ (crc >> 8)
        }
        return crc ^ 0xFFFF_FFFF
    }
}

extension [UInt8] {
    /// A little-endian `UInt16` at `offset`, as an `Int`; nil past the end.
    fileprivate func u16(_ offset: Int) -> Int? {
        guard offset >= 0, offset + 2 <= count else { return nil }
        return Int(self[offset]) | Int(self[offset + 1]) << 8
    }

    /// A little-endian `UInt32` at `offset`; nil past the end.
    fileprivate func u32(_ offset: Int) -> UInt32? {
        guard offset >= 0, offset + 4 <= count else { return nil }
        return (0..<4).reduce(UInt32(0)) { value, index in value | UInt32(self[offset + index]) << (8 * index) }
    }
}
