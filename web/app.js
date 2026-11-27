document.querySelectorAll("[data-demo]").forEach(button => {
    button.addEventListener("click", () => {
        const form = document.querySelector("form[action='/login']");
        const admin = button.dataset.demo === "admin";
        form.elements.email.value = admin ? "admin@campus.test" : "student@campus.test";
        form.elements.password.value = admin ? "Admin123!" : "Student123!";
        form.querySelector("button").focus();
    });
});

const search = document.querySelector("#search");
const filters = [...document.querySelectorAll("[data-filter]")];
const cards = [...document.querySelectorAll("[data-category]")];
let category = "All";

function updateCourses() {
    const query = search.value.trim().toLowerCase();
    let visible = 0;
    for (const card of cards) {
        const matchesCategory = category === "All" || card.dataset.category === category;
        card.hidden = !matchesCategory || !card.dataset.title.toLowerCase().includes(query);
        if (!card.hidden) visible++;
    }
    document.querySelector("#empty").hidden = visible !== 0;
}

if (search) {
    search.addEventListener("input", updateCourses);
    filters.forEach(button => button.addEventListener("click", () => {
        category = button.dataset.filter;
        filters.forEach(filter => filter.setAttribute("aria-pressed", String(filter === button)));
        updateCourses();
    }));
}
