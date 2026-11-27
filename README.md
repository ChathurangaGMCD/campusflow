# CampusFlow

CampusFlow is a local student dashboard with separate student and administrator workspaces. It uses Java 21, the JDK HTTP server, server-rendered HTML, CSS and vanilla JavaScript. Account records and lesson progress persist in a local Java Properties file.

## Quick start

1. Extract the ZIP. Make sure JDK 21 is installed. Open a terminal and run `java -version` to verify it.
2. On Windows, double-click `Start-CampusFlow.bat`. In IntelliJ, open the extracted CampusFlow folder and run `java CampusFlow.java` in the built-in terminal. On macOS or Linux, run `sh start.sh`.
3. Open [http://localhost:8080](http://localhost:8080). Keep the server window open while using the dashboard.
4. If port 8080 is busy, run `java CampusFlow.java 8081` and open [http://localhost:8081](http://localhost:8081).

No Maven, packages, MySQL configuration or internet connection are needed after JDK 21 is installed.

| Role | Email | Password |
| --- | --- | --- |
| Student | student@campus.test | Student123! |
| Administrator | admin@campus.test | Admin123! |

The login page has buttons to fill either demo account. Click **Sign in** after selecting one.

## Interview demo

1. Sign in as the student. Show how course search and category filters work.
2. Continue **Designing Better Interfaces**, mark the next lesson complete and return to the dashboard to show the updated progress.
3. Sign out and sign in as the administrator. Show the student's updated lesson count. Create a student with a unique email and an initial password of at least eight characters.
4. Sign out and sign in with the new account to show its separate progress.

**How it works:** Java handles routing, login, sessions, role checks and disk writes. Passwords are stored as salted PBKDF2 hashes. A session cookie identifies the signed-in user, and the server checks a CSRF token on authenticated form submissions. CSS controls the responsive layout, and JavaScript handles search, filters and demo form filling.

This project is designed for a local interview demo. It binds to loopback and includes published demo credentials. Courses contain lesson checklists. The server creates `data/campus.properties` on first run. To reset the demo, stop the server and move that file out of the data directory before restarting. Accounts and progress in the moved file will be unavailable until it is restored.

## Push to GitHub

Create an empty GitHub repository, then run these commands from the extracted
CampusFlow folder. Replace `YOUR_USERNAME` with your GitHub username.

```powershell
git init -b main
git add .
git commit -m "Initial CampusFlow project"
git remote add origin https://github.com/YOUR_USERNAME/campusflow.git
git push -u origin main
```

The repository includes the Java backend, browser frontend, and launch scripts.
The generated `data/` folder is ignored by Git.
