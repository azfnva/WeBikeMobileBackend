import io.javalin.Javalin
import io.javalin.rendering.template.JavalinThymeleaf
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction

// 1. Skema Database (Pastikan nama tabel & kolom sesuai di pgAdmin 4)
object Parts : Table("onderdil") {
    val id = integer("id").autoIncrement()
    val nama = varchar("nama_part", 100)
    val harga = long("harga")
    override val primaryKey = PrimaryKey(id)
}

// TAMBAHKAN: Skema Tabel Users agar data registrasi tersimpan
object Users : Table("users") {
    val id = integer("id").autoIncrement()
    val email = varchar("email", 100)
    val username = varchar("username", 50).uniqueIndex()
    val password = varchar("password", 255)
    override val primaryKey = PrimaryKey(id)
}

fun main() {
    // Koneksi ke PostgreSQL pgAdmin 4
    Database.connect("jdbc:postgresql://localhost:5432/webike_db", "org.postgresql.Driver", "postgres", "azfa")

    // 2. Paksa Sinkronisasi Tabel
    transaction {
        addLogger(StdOutSqlLogger) // Tambahkan ini untuk melihat proses SQL di terminal
        SchemaUtils.create(Parts, Users)
    }

    val app = Javalin.create { config ->
        config.fileRenderer(JavalinThymeleaf())
        config.bundledPlugins.enableCors { cors ->
            cors.addRule { it.anyHost() }
        }
    }.start(7070)

    // --- WEB ROUTES (Dashboard Browser) ---
    app.get("/") { ctx -> ctx.redirect("/login") }
    app.get("/login") { ctx -> ctx.render("templates/login.html") }

    app.post("/login") { ctx ->
        val user = ctx.formParam("username")
        val pass = ctx.formParam("password")
        if (user == "admin" && pass == "admin123") {
            ctx.sessionAttribute("currentUser", user)
            ctx.redirect("/dashboard")
        } else {
            ctx.render("templates/login.html", mapOf("error" to true))
        }
    }

    app.get("/dashboard") { ctx ->
        if (ctx.sessionAttribute<String>("currentUser") == null) {
            ctx.redirect("/login")
            return@get
        }
        val dataOnderdil = transaction {
            Parts.selectAll().map {
                mapOf("id" to it[Parts.id], "nama" to it[Parts.nama], "harga" to it[Parts.harga])
            }
        }
        ctx.render("templates/dashboard.html", mapOf("items" to dataOnderdil))
    }

    // --- API ROUTES (KHUSUS ANDROID) ---

    // 1. API Registrasi
    app.post("/api/register") { ctx ->
        val item = ctx.bodyAsClass(Map::class.java)

        // Tambahkan logging ini untuk debug
        println("Menerima pendaftaran: $item")

        val uEmail = item["email"].toString()
        val uName = item["username"].toString()
        val uPass = item["password"].toString()

        try {
            transaction {
                Users.insert {
                    it[email] = uEmail
                    it[username] = uName
                    it[password] = uPass
                }
            }
            println("User $uName berhasil disimpan ke pgAdmin!")
            ctx.status(201).json(mapOf("status" to "success"))
        } catch (e: Exception) {
            println("Gagal simpan: ${e.message}")
            ctx.status(409).json(mapOf("status" to "error", "message" to "Username sudah terdaftar!"))
        }
    }
    // API Login Android (Mengecek kredensial ke Database)
    app.post("/api/login") { ctx ->
        val credentials = ctx.bodyAsClass(Map::class.java)
        val userReq = credentials["username"].toString()
        val passReq = credentials["password"].toString()

        val userExists = transaction {
            // REVISI: Menggunakan select { ... } sebagai pengganti selectAll().where
            Users.select { (Users.username eq userReq) and (Users.password eq passReq) }
                .singleOrNull()
        }

        if (userExists != null || (userReq == "admin" && passReq == "admin123")) {
            ctx.json(mapOf("status" to "success", "message" to "Login Berhasil"))
        } else {
            ctx.status(401).json(mapOf("status" to "error", "message" to "Username atau Password Salah"))
        }
    }

    // API Get Parts
    app.get("/api/parts") { ctx ->
        val data = transaction {
            Parts.selectAll().map {
                mapOf("id" to it[Parts.id], "nama" to it[Parts.nama], "harga" to it[Parts.harga])
            }
        }
        ctx.json(data)
    }

    // --- API CRUD UNTUK ANDROID ---

    // 1. Tambah Barang
    app.post("/api/parts/add") { ctx ->
        val item = ctx.bodyAsClass(Map::class.java)
        println("Menerima input barang: $item") // Tambahkan log ini untuk memastikan data sampai

        try {
            transaction {
                Parts.insert {
                    it[nama] = item["nama"].toString()
                    it[harga] = item["harga"].toString().toLong()
                }
            }
            ctx.status(201).json(mapOf("status" to "success"))
        } catch (e: Exception) {
            println("Error Database: ${e.message}")
            ctx.status(500).json(mapOf("status" to "error"))
        }
    }

    // 2. Edit Barang
    app.post("/api/parts/edit/{id}") { ctx ->
        val idEdit = ctx.pathParam("id").toInt()
        val item = ctx.bodyAsClass(Map::class.java)
        transaction {
            Parts.update({ Parts.id eq idEdit }) {
                it[nama] = item["nama"].toString()
                it[harga] = item["harga"].toString().toLong()
            }
        }
        ctx.json(mapOf("status" to "success"))
    }

    // 3. Hapus Barang
    app.delete("/api/parts/delete/{id}") { ctx ->
        val idHapus = ctx.pathParam("id").toInt()
        transaction {
            Parts.deleteWhere { Parts.id eq idHapus }
        }
        ctx.status(200).json(mapOf("status" to "success")) // Tambahkan status 200
    }

    // --- FORM ACTION ROUTES (CRUD Web) ---
    app.post("/add") { ctx ->
        val namaBaru = ctx.formParam("nama") ?: ""
        val hargaBaru = ctx.formParam("harga")?.toLong() ?: 0
        transaction { Parts.insert { it[nama] = namaBaru; it[harga] = hargaBaru } }
        ctx.redirect("/dashboard")
    }

    app.post("/edit") { ctx ->
        val idEdit = ctx.formParam("id")?.toInt() ?: 0
        val namaEdit = ctx.formParam("nama") ?: ""
        val hargaEdit = ctx.formParam("harga")?.toLong() ?: 0
        transaction {
            Parts.update({ Parts.id eq idEdit }) { it[nama] = namaEdit; it[harga] = hargaEdit }
        }
        ctx.redirect("/dashboard")
    }

    app.get("/delete/{id}") { ctx ->
        val idHapus = ctx.pathParam("id").toInt()
        transaction { Parts.deleteWhere { Parts.id eq idHapus } }
        ctx.redirect("/dashboard")
    }

    app.get("/logout") { ctx ->
        ctx.req().session.invalidate()
        ctx.redirect("/login")
    }

    // Tambahkan ini tepat sebelum 'app.get("/")'
    app.before { ctx ->
        println("Request Masuk: ${ctx.method()} ${ctx.path()}")
    }
}