package ru.investnavigator.backend

import com.zaxxer.hikari.HikariConfig
import com.zaxxer.hikari.HikariDataSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.flywaydb.core.Flyway
import java.sql.Connection
import java.sql.PreparedStatement
import java.sql.ResultSet
import javax.sql.DataSource

internal class Database(url: String, user: String, password: String) : AutoCloseable {
    private val pool = HikariDataSource(HikariConfig().apply {
        jdbcUrl = url
        username = user
        this.password = password
        maximumPoolSize = 6
        connectionTimeout = 3_000
    })
    val dataSource: DataSource get() = pool

    init {
        try {
            Flyway.configure().dataSource(pool).load().migrate()
        } catch (error: Exception) {
            pool.close()
            throw error
        }
    }

    suspend fun <T> read(block: (Connection) -> T): T =
        withContext(Dispatchers.IO) { pool.connection.use(block) }

    override fun close() = pool.close()
}

private fun Connection.statement(sql: String, parameters: Array<out Any?>): PreparedStatement =
    prepareStatement(sql).apply {
        parameters.forEachIndexed { index, value -> setObject(index + 1, value) }
    }

internal fun <T> Connection.rows(sql: String, vararg parameters: Any?, map: (ResultSet) -> T): List<T> =
    statement(sql, parameters).use { statement ->
        statement.executeQuery().use { result ->
            buildList {
                while (result.next()) add(map(result))
            }
        }
    }
