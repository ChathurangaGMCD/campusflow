import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

public class CampusFlow {
    record Course(String name, String category, String teacher, List<String> lessons) {}
    record Session(String email, String csrf, Instant expires) {}
    static final Course[] COURSES = {
        new Course("Designing Better Interfaces", "Design", "Alex Chen", List.of("Introduction to UX", "Visual hierarchy", "Designing accessible components", "Building your first prototype")),
        new Course("Startup Finance Essentials", "Business", "Priya Kapoor", List.of("Revenue and costs", "Cash flow fundamentals", "Building a pitch deck", "Forecasting a budget")),
        new Course("Java Beyond the Basics", "Programming", "Mia Roberts", List.of("Working with collections", "Handling exceptions", "Reading and writing files", "Building a small web API"))
    };
    static final Path DATA = Path.of("data", "campus.properties");
    static final SecureRandom RANDOM = new SecureRandom();
    static final Map<String, Session> SESSIONS = new ConcurrentHashMap<>();
    static Properties users = new Properties();
    static String template;

    public static void main(String[] args) throws Exception {
        Files.createDirectories(DATA.getParent());
        if (Files.exists(DATA)) {
            try (var input = Files.newInputStream(DATA)) { users.load(input); }
        } else {
            Properties seed = new Properties();
            add(seed, "student@campus.test", "Student123!", "Jordan Mitchell", "student");
            add(seed, "admin@campus.test", "Admin123!", "Taylor Morgan", "admin");
            seed.setProperty("student@campus.test.progress.0", "2");
            seed.setProperty("student@campus.test.progress.1", "1");
            save(seed);
        }
        template = Files.readString(Path.of("web", "page.html"));
        int port = args.length == 0 ? 8080 : Integer.parseInt(args[0]);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
        server.createContext("/", CampusFlow::handle);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        System.out.println("CampusFlow is running at http://localhost:" + port);
    }

    static String token() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
    static byte[] hash(String password, String salt) throws Exception {
        var spec = new PBEKeySpec(password.toCharArray(), Base64.getUrlDecoder().decode(salt), 120_000, 256);
        try {
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
        } finally { spec.clearPassword(); }
    }
    static void add(Properties target, String email, String password, String name, String role) throws Exception {
        String salt = token();
        target.setProperty(email + ".name", name);
        target.setProperty(email + ".role", role);
        target.setProperty(email + ".salt", salt);
        target.setProperty(email + ".hash", Base64.getEncoder().encodeToString(hash(password, salt)));
    }
    static synchronized void save(Properties next) throws IOException {
        Path temp = Files.createTempFile(DATA.getParent(), "campus-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) { next.store(out, "CampusFlow local data"); }
            try { Files.move(temp, DATA, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException e) { Files.move(temp, DATA, StandardCopyOption.REPLACE_EXISTING); }
            users = next;
        } finally { Files.deleteIfExists(temp); }
    }
    static synchronized Properties snapshot() {
        Properties copy = new Properties();
        copy.putAll(users);
        return copy;
    }
    static int progress(Properties data, String email, int course) {
        return Integer.parseInt(data.getProperty(email + ".progress." + course, "0"));
    }
    static synchronized void complete(String email, int course, int lesson) throws IOException {
        Properties next = snapshot();
        if (lesson == progress(next, email, course) && lesson < COURSES[course].lessons.size()) {
            next.setProperty(email + ".progress." + course, Integer.toString(lesson + 1));
            save(next);
        }
    }
    static synchronized boolean register(String email, String name, String password) throws Exception {
        Properties next = snapshot();
        if (next.containsKey(email + ".role")) return false;
        add(next, email, password, name, "student");
        save(next);
        return true;
    }
    static String cookie(HttpExchange x) {
        for (String part : x.getRequestHeaders().getFirst("Cookie") == null
                ? new String[0] : x.getRequestHeaders().getFirst("Cookie").split(";")) {
            if (part.strip().startsWith("campus=")) return part.strip().substring(7);
        }
        return "";
    }
    static Map<String, String> form(HttpExchange x) throws IOException {
        byte[] bytes = x.getRequestBody().readNBytes(8193);
        if (bytes.length > 8192) throw new IllegalArgumentException("Form too large");
        Map<String, String> form = new HashMap<>();
        for (String pair : new String(bytes, StandardCharsets.UTF_8).split("&")) {
            String[] fields = pair.split("=", 2);
            if (fields.length == 2) form.put(URLDecoder.decode(fields[0], StandardCharsets.UTF_8),
                    URLDecoder.decode(fields[1], StandardCharsets.UTF_8));
        }
        return form;
    }
    static void handle(HttpExchange x) throws IOException {
        try {
            String path = x.getRequestURI().getPath();
            String method = x.getRequestMethod();
            if (method.equals("GET") && (path.equals("/app.css") || path.equals("/app.js"))) {
                send(x, 200, path.endsWith(".css") ? "text/css" : "text/javascript",
                        Files.readString(Path.of("web" + path)));
                return;
            }
            if (!method.equals("GET") && !method.equals("POST")) { send(x, 405, "text/plain", "Method not allowed"); return; }
            String key = cookie(x);
            Session session = SESSIONS.get(key);
            if (session != null && session.expires.isBefore(Instant.now())) {
                SESSIONS.remove(key);
                session = null;
            }
            Properties data = snapshot();
            boolean post = method.equals("POST");
            if (path.equals("/login")) {
                if (!post) {
                    if (session != null) redirect(x, "/");
                    else login(x, 200, "");
                    return;
                }
                if (!sameOrigin(x)) { send(x, 403, "text/plain", "Invalid origin"); return; }
                var fields = form(x);
                String email = fields.getOrDefault("email", "").strip().toLowerCase(Locale.ROOT);
                String password = fields.getOrDefault("password", "");
                String salt = data.getProperty(email + ".salt");
                if (salt == null || password.length() > 128 || !MessageDigest.isEqual(
                        hash(password, salt), Base64.getDecoder().decode(data.getProperty(email + ".hash")))) {
                    login(x, 401, "Email or password is incorrect.");
                    return;
                }
                SESSIONS.entrySet().removeIf(entry -> entry.getValue().expires.isBefore(Instant.now()));
                SESSIONS.remove(key);
                String newKey = token();
                SESSIONS.put(newKey, new Session(email, token(), Instant.now().plus(Duration.ofHours(8))));
                x.getResponseHeaders().set("Set-Cookie", "campus=" + newKey + "; Path=/; HttpOnly; SameSite=Strict");
                redirect(x, "/");
                return;
            }
            if (session == null) { redirect(x, "/login"); return; }
            String role = data.getProperty(session.email + ".role");
            boolean admin = role.equals("admin");
            if (post) {
                var fields = form(x);
                if (!sameOrigin(x) || !session.csrf.equals(fields.get("csrf"))) {
                    send(x, 403, "text/plain", "Invalid request");
                    return;
                }
                switch (path) {
                    case "/logout" -> {
                        SESSIONS.remove(key);
                        x.getResponseHeaders().set("Set-Cookie", "campus=; Path=/; Max-Age=0; HttpOnly; SameSite=Strict");
                        redirect(x, "/login");
                    }
                    case "/admin/students" -> {
                        if (!admin) { send(x, 403, "text/plain", "Administrator access required"); return; }
                        String email = fields.getOrDefault("email", "").strip().toLowerCase(Locale.ROOT);
                        String name = fields.getOrDefault("name", "").strip();
                        String password = fields.getOrDefault("password", "");
                        if (name.isBlank() || name.length() > 80 || email.length() > 120 ||
                                !email.matches("[a-z0-9._%+-]+@[a-z0-9.-]+\\.[a-z]{2,}") ||
                                password.length() < 8 || password.length() > 128) {
                            adminPage(x, session, data, 400, "Enter a valid name, email and password (8–128 characters).");
                        } else if (!register(email, name, password)) {
                            adminPage(x, session, snapshot(), 409, "That email is already registered.");
                        } else redirect(x, "/admin?created=1");
                    }
                    case "/complete" -> {
                        if (admin) { send(x, 403, "text/plain", "Student access required"); return; }
                        int course = Integer.parseInt(fields.getOrDefault("course", "-1"));
                        int lesson = Integer.parseInt(fields.getOrDefault("lesson", "-1"));
                        if (course < 0 || course >= COURSES.length || lesson < 0 || lesson >= COURSES[course].lessons.size())
                            throw new IllegalArgumentException("Invalid lesson");
                        complete(session.email, course, lesson);
                        redirect(x, "/course/" + course);
                    }
                    default -> send(x, 404, "text/plain", "Page not found");
                }
                return;
            }
            if (path.equals("/admin")) {
                if (!admin) { send(x, 403, "text/plain", "Administrator access required"); return; }
                adminPage(x, session, data, 200, "created=1".equals(x.getRequestURI().getQuery()) ? "Student account created." : "");
            } else if (path.equals("/")) {
                if (admin) redirect(x, "/admin");
                else dashboard(x, session, data);
            } else if (path.matches("/course/[0-2]")) {
                if (admin) { send(x, 403, "text/plain", "Student access required"); return; }
                lessonPage(x, session, data, path.charAt(path.length() - 1) - '0');
            } else send(x, 404, "text/plain", "Page not found");
        } catch (IllegalArgumentException e) { send(x, 400, "text/plain", "Invalid request"); }
        catch (Exception e) {
            e.printStackTrace();
            send(x, 500, "text/plain", "CampusFlow could not finish this request.");
        } finally { x.close(); }
    }
    static boolean sameOrigin(HttpExchange x) {
        String origin = x.getRequestHeaders().getFirst("Origin");
        return origin == null || origin.equals("http://" + x.getRequestHeaders().getFirst("Host"));
    }
    static String esc(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }
    static void send(HttpExchange x, int status, String type, String body) throws IOException {
        var headers = x.getResponseHeaders();
        headers.set("Content-Type", type + "; charset=utf-8");
        headers.set("Cache-Control", "no-store");
        headers.set("X-Content-Type-Options", "nosniff");
        headers.set("Content-Security-Policy", "default-src 'self'; frame-ancestors 'none'; form-action 'self'; base-uri 'none'");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        x.sendResponseHeaders(status, bytes.length);
        x.getResponseBody().write(bytes);
    }
    static void redirect(HttpExchange x, String path) throws IOException {
        x.getResponseHeaders().set("Location", path);
        x.getResponseHeaders().set("Cache-Control", "no-store");
        x.sendResponseHeaders(303, -1);
    }
    static void page(HttpExchange x, int status, String title, String body) throws IOException {
        send(x, status, "text/html", template.replace("{{TITLE}}", title).replace("{{BODY}}", body));
    }
    static String csrf(Session s) { return "<input type='hidden' name='csrf' value='" + s.csrf + "'>"; }
    static String brand() { return "<a class='brand' href='/'><span>↗</span> CampusFlow</a>"; }
    static void login(HttpExchange x, int status, String message) throws IOException {
        page(x, status, "Sign in", """
          <main class="login"><section class="login-art">
            """ + brand() + """
            <div class="art-content"><div class="rings" aria-hidden="true"></div><div class="art-copy"><span class="tag">YOUR LEARNING WORKSPACE</span>
            <h1>Make progress.<br>Keep moving.</h1><p>Pick up where you left off and see how far you’ve come.</p></div></div>
          </section><section class="login-form"><div><p class="eyebrow">CAMPUSFLOW</p><h2>Welcome back</h2><p class="muted">Sign in to open your workspace.</p>
          """ + notice(message, false) + """
          <form method="post" action="/login"><label>Email address<input name="email" type="email" autocomplete="username" required maxlength="120" placeholder="you@example.com"></label>
          <label>Password<input name="password" type="password" autocomplete="current-password" required maxlength="128" placeholder="Enter your password"></label>
          <button class="primary wide">Sign in <span>→</span></button></form>
          <div class="demo"><strong>Try a demo account</strong><div><button type="button" data-demo="student">Student demo</button><button type="button" data-demo="admin">Admin demo</button></div></div>
          </div></section></main>
          """);
    }
    static String notice(String message, boolean success) {
        return message.isEmpty() ? "" : "<p role='status' class='notice " + (success ? "success" : "") + "'>" + esc(message) + "</p>";
    }
    static String layout(Session s, Properties data, boolean admin, String body) {
        String name = data.getProperty(s.email + ".name");
        String navigation = admin ? "<a class='selected' href='/admin'>▦ &nbsp; Student directory</a>"
                : "<a class='selected' href='/'>▦ &nbsp; Overview</a><a href='/#courses'>▤ &nbsp; My courses</a><a href='/#lessons'>☷ &nbsp; Next lessons</a>";
        return "<div class='shell'><aside>" + brand() + "<p class='nav-label'>WORKSPACE</p><nav>" + navigation
                + "</nav><form class='logout' method='post' action='/logout'>" + csrf(s)
                + "<button>↪ &nbsp; Sign out</button></form></aside><main class='main'><header class='top'><span>"
                + (admin ? "Administration" : "Learning workspace") + "</span><div class='profile'><span class='avatar'>"
                + esc(new String(Character.toChars(name.codePointAt(0))).toUpperCase(Locale.ROOT))
                + "</span><div><strong>" + esc(name) + "</strong><small>" + (admin ? "Administrator" : "Student") + "</small></div></div></header>"
                + body + "</main></div>";
    }
    static void dashboard(HttpExchange x, Session s, Properties data) throws IOException {
        StringBuilder cards = new StringBuilder();
        StringBuilder next = new StringBuilder();
        int total = 0;
        int finished = 0;
        for (int i = 0; i < COURSES.length; i++) {
            Course course = COURSES[i];
            int count = progress(data, s.email, i);
            int size = course.lessons.size();
            total += count;
            if (count == size) finished++;
            cards.append("""
                <article class="course tone%d" data-category="%s" data-title="%s">
                <div class="course-top"><span class="tag">%s</span><span class="course-index" aria-hidden="true">%s</span></div>
                <h3>%s</h3><div class="progress-label"><span>Progress</span><span>%d / %d lessons</span></div>
                <progress value="%d" max="%d" aria-label="Course progress"></progress>
                <div class="course-bottom"><span>%s</span><a href="/course/%d">%s →</a></div></article>
                """.formatted(i, course.category, course.name, course.category, List.of("✳", "◈", "◇").get(i),
                        course.name, count, size, count, size, course.teacher, i,
                        count == size ? "Review" : count == 0 ? "Start" : "Continue"));
            if (count < size) next.append("<a class='lesson-row' href='/course/").append(i).append("'><span class='lesson-icon'>▷</span><span><strong>")
                    .append(course.lessons.get(count)).append("</strong><small>").append(course.name).append("</small></span><span class='teacher'>")
                    .append(course.teacher).append("</span><span aria-hidden='true'>→</span></a>");
        }
        String name = data.getProperty(s.email + ".name").split(" ", 2)[0];
        String body = """
          <section class="intro"><div><p class="eyebrow">STUDENT DASHBOARD</p><h1>Welcome back, %s.</h1><p class="muted">Pick up where you left off.</p></div>
          <div class="summary"><div><strong>%d</strong><small>Courses</small></div><div><strong>%d</strong><small>Lessons done</small></div><div><strong>%d</strong><small>Courses done</small></div></div></section>
          <section id="courses"><div class="section-head"><h2>My courses</h2><label class="search"><span aria-hidden="true">⌕</span><input id="search" type="search" aria-label="Find a course" placeholder="Find a course"></label></div>
          <div class="filters" aria-label="Filter courses"><button type="button" aria-pressed="true" data-filter="All">All courses</button><button type="button" aria-pressed="false" data-filter="Design">Design</button><button type="button" aria-pressed="false" data-filter="Business">Business</button><button type="button" aria-pressed="false" data-filter="Programming">Programming</button></div>
          <div class="cards">%s</div><p id="empty" role="status" hidden>No courses match your search.</p></section>
          <div class="lower"><section class="panel" id="lessons"><div class="section-head"><h2>Next lessons</h2></div>%s</section>
          <section class="spotlight"><p class="eyebrow">COURSE SPOTLIGHT</p><span aria-hidden="true">✳</span><h2>Java Beyond<br>the Basics</h2><a href="/course/2">Explore course →</a></section></div>
          """.formatted(esc(name), COURSES.length, total, finished, cards,
                next.isEmpty() ? "<p class='muted'>You’ve completed all your lessons.</p>" : next.toString());
        page(x, 200, "Student dashboard", layout(s, data, false, body));
    }
    static void lessonPage(HttpExchange x, Session s, Properties data, int id) throws IOException {
        Course course = COURSES[id];
        int count = progress(data, s.email, id);
        StringBuilder rows = new StringBuilder();
        for (int i = 0; i < course.lessons.size(); i++) {
            rows.append("<li><div><strong>").append(course.lessons.get(i)).append("</strong><small>")
                    .append(i < count ? "Completed" : i == count ? "Ready to mark complete" : "Upcoming")
                    .append("</small></div>");
            if (i == count) rows.append("<form method='post' action='/complete'>").append(csrf(s))
                    .append("<input type='hidden' name='course' value='").append(id)
                    .append("'><input type='hidden' name='lesson' value='").append(i)
                    .append("'><button class='primary'>Mark complete</button></form>");
            rows.append("</li>");
        }
        String body = "<section class='intro'><div><a class='back' href='/'>← Dashboard</a><p class='eyebrow'>" + course.category
                + "</p><h1>" + course.name + "</h1><p class='muted'>Instructor · " + course.teacher + "</p></div></section>"
                + "<section class='panel'><div class='section-head'><h2>Lesson checklist</h2><span>" + count + " / "
                + course.lessons.size() + " completed</span></div><ol class='checklist'>" + rows + "</ol></section>";
        page(x, 200, course.name, layout(s, data, false, body));
    }
    static void adminPage(HttpExchange x, Session s, Properties data, int status, String message) throws IOException {
        List<String> students = data.stringPropertyNames().stream()
                .filter(k -> k.endsWith(".role") && data.getProperty(k).equals("student"))
                .map(k -> k.substring(0, k.length() - 5)).sorted().toList();
        StringBuilder rows = new StringBuilder();
        for (String email : students) {
            int completed = 0;
            for (int i = 0; i < COURSES.length; i++) completed += progress(data, email, i);
            rows.append("<tr><td>").append(esc(data.getProperty(email + ".name"))).append("</td><td>")
                    .append(esc(email)).append("</td><td>").append(completed).append("</td></tr>");
        }
        String body = """
          <section class="intro"><div><p class="eyebrow">ADMIN DASHBOARD</p><h1>Student directory</h1><p class="muted">Create student accounts and review lesson progress.</p></div>
          <div class="summary"><div><strong>%d</strong><small>Students</small></div></div></section>
          %s<div class="admin-grid"><section class="panel"><h2>Enrolled students</h2><div class="table-scroll"><table><thead><tr><th>Name</th><th>Email</th><th>Lessons done</th></tr></thead><tbody>%s</tbody></table></div></section>
          <section class="panel"><h2>Add a student</h2><form method="post" action="/admin/students">%s
          <label>Full name<input name="name" required maxlength="80"></label>
          <label>Email address<input name="email" type="email" required maxlength="120"></label>
          <label>Initial password<input name="password" type="password" required minlength="8" maxlength="128" autocomplete="new-password"></label>
          <button class="primary wide">Create student</button></form></section></div>
          """.formatted(students.size(), notice(message, status == 200), rows, csrf(s));
        page(x, status, "Admin dashboard", layout(s, data, true, body));
    }
}
