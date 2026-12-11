import Foundation
import GRDB

/// The shape of a table, as both Room's exported schema and SQLite describe it,
/// so the two can be compared with `==`.
struct TableShape: Equatable, CustomStringConvertible {
    struct ColumnShape: Equatable {
        var name: String
        var type: String
        var notNull: Bool
        var defaultValue: String?
    }

    struct IndexShape: Hashable {
        var name: String
        var unique: Bool
        var columns: [String]
    }

    struct ForeignKeyShape: Hashable {
        var table: String
        var columns: [String]
        var referencedColumns: [String]
        var onUpdate: String
        var onDelete: String
    }

    var columns: [ColumnShape]
    var primaryKey: [String]
    var indices: Set<IndexShape>
    var foreignKeys: Set<ForeignKeyShape>

    var description: String {
        let columnText = columns.map { "\($0.name) \($0.type)\($0.notNull ? " NOT NULL" : "")" }
        return "columns: \(columnText), pk: \(primaryKey), indices: \(indices), fks: \(foreignKeys)"
    }
}

/// Room's exported schema JSON (`android/core/database/schemas/.../N.json`),
/// copied into the test bundle as `N.json`.
struct RoomSchema: Decodable {
    struct Body: Decodable {
        var version: Int
        var entities: [Entity]
    }

    struct Entity: Decodable {
        var tableName: String
        var fields: [Field]
        var primaryKey: PrimaryKey
        var indices: [Index]?
        var foreignKeys: [ForeignKey]?
    }

    struct Field: Decodable {
        var columnName: String
        var affinity: String
        /// Room leaves the key out for a nullable column.
        var notNull: Bool?
        var defaultValue: String?
    }

    struct PrimaryKey: Decodable {
        var columnNames: [String]
    }

    struct Index: Decodable {
        var name: String
        var unique: Bool
        var columnNames: [String]
    }

    struct ForeignKey: Decodable {
        var table: String
        var onDelete: String
        var onUpdate: String
        var columns: [String]
        var referencedColumns: [String]
    }

    var database: Body

    private final class BundleToken {}

    /// Loads Room's exported schema for a version from the test bundle.
    static func load(version: Int) throws -> RoomSchema {
        let bundle = Bundle(for: BundleToken.self)
        guard let url = bundle.url(forResource: "\(version)", withExtension: "json") else {
            throw CocoaError(.fileNoSuchFile)
        }
        return try JSONDecoder().decode(RoomSchema.self, from: Data(contentsOf: url))
    }

    /// Every table's shape, by table name.
    var tables: [String: TableShape] {
        var result: [String: TableShape] = [:]
        for entity in database.entities {
            let columns = entity.fields.map {
                TableShape.ColumnShape(
                    name: $0.columnName, type: $0.affinity, notNull: $0.notNull ?? false, defaultValue: $0.defaultValue)
            }
            let indices = (entity.indices ?? []).map {
                TableShape.IndexShape(name: $0.name, unique: $0.unique, columns: $0.columnNames)
            }
            let foreignKeys = (entity.foreignKeys ?? []).map {
                TableShape.ForeignKeyShape(
                    table: $0.table, columns: $0.columns, referencedColumns: $0.referencedColumns,
                    onUpdate: $0.onUpdate, onDelete: $0.onDelete)
            }
            result[entity.tableName] = TableShape(
                columns: columns, primaryKey: entity.primaryKey.columnNames, indices: Set(indices),
                foreignKeys: Set(foreignKeys))
        }
        return result
    }
}

/// Reads table shapes from a live SQLite database.
enum LiveSchema {
    /// The app's tables: everything but SQLite's and GRDB's own bookkeeping.
    static func tableNames(_ db: Database) throws -> Set<String> {
        let names = try String.fetchAll(
            db,
            sql: """
                SELECT name FROM sqlite_master
                WHERE type = 'table' AND name NOT LIKE 'sqlite_%' AND name != 'grdb_migrations'
                """)
        return Set(names)
    }

    static func shape(of table: String, in db: Database) throws -> TableShape {
        let columns = try db.columns(in: table).map {
            TableShape.ColumnShape(
                name: $0.name, type: $0.type, notNull: $0.isNotNull, defaultValue: $0.defaultValueSQL)
        }
        let primaryKey = try db.primaryKey(table).columns
        let indices = try db.indexes(on: table)
            .filter { $0.origin == .createIndex }
            .map { TableShape.IndexShape(name: $0.name, unique: $0.isUnique, columns: $0.columns) }
        let rows = try Row.fetchAll(db, sql: "PRAGMA foreign_key_list(\(table.quotedDatabaseIdentifier))")
        let grouped = Dictionary(grouping: rows) { row -> Int in row["id"] }
        let foreignKeys = grouped.values.map { group in
            let ordered = group.sorted { (lhs: Row, rhs: Row) -> Bool in
                let left: Int = lhs["seq"]
                let right: Int = rhs["seq"]
                return left < right
            }
            return TableShape.ForeignKeyShape(
                table: ordered[0]["table"], columns: ordered.map { $0["from"] },
                referencedColumns: ordered.map { $0["to"] }, onUpdate: ordered[0]["on_update"],
                onDelete: ordered[0]["on_delete"])
        }
        return TableShape(
            columns: columns, primaryKey: primaryKey, indices: Set(indices), foreignKeys: Set(foreignKeys))
    }
}
