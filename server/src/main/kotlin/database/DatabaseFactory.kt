package database

import java.sql.Connection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.vendors.currentDialectMetadata
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.transactions.transactionManager

/** Wraps the Exposed [Database] so every query runs on the IO dispatcher. */
class Db(val database: Database) {
    suspend fun <T> query(block: JdbcTransaction.() -> T): T =
        withContext(Dispatchers.IO) { transaction(database) { block() } }
}

object DatabaseFactory {
    /**
     * The drinks everyone can log, by their Swedish names, which the apps translate (shared `drinkName`). Ones missing
     * from a database are added on start-up, so older databases, which only have Vatten, get the rest too.
     */
    private val defaultDrinks = listOf("Vatten", "Kolsyrat vatten", "Kaffe", "Te", "Mjölk", "Juice", "Läsk")

    fun init(jdbcUrl: String): Db {
        val database = Database.connect(jdbcUrl, driver = "org.sqlite.JDBC")
        database.transactionManager.defaultIsolationLevel = Connection.TRANSACTION_SERIALIZABLE

        transaction(database) {
            val tables = arrayOf(Users, Drinks, DrinkLogs, Friendships, DeviceTokens, Feedback)
            SchemaUtils.create(*tables)
            addMissingColumns(*tables)
            val existing = Drinks.selectAll().map { it[Drinks.name].lowercase() }.toSet()
            defaultDrinks.filter { it.lowercase() !in existing }.forEach { drinkName -> Drinks.insert { it[name] = drinkName } }
        }

        println("✅ Database initialized successfully!")
        return Db(database)
    }

    /**
     * Adds columns that were introduced after a database was first created. Only plain additions are
     * handled, which is all SQLite can do in place, so new columns need a default for existing rows.
     */
    private fun JdbcTransaction.addMissingColumns(vararg tables: Table) {
        val existing = currentDialectMetadata.tableColumns(*tables)
        tables.forEach { table ->
            val names = existing[table].orEmpty().map { it.name.lowercase() }
            table.columns
                .filter { it.name.lowercase() !in names }
                .forEach { column -> column.ddl.forEach { exec(it) } }
        }
    }
}
