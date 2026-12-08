import sqlite3
from pathlib import Path

db_path = Path(__file__).parent / "hospital.db"
if db_path.exists():
    db_path.unlink()

conn = sqlite3.connect(db_path)
cur = conn.cursor()

cur.execute("""
CREATE TABLE patients (
    patient_id INTEGER PRIMARY KEY,
    full_name TEXT NOT NULL,
    age INTEGER NOT NULL,
    zip_code TEXT NOT NULL,
    gender TEXT NOT NULL,
    patient_diagnosis TEXT NOT NULL,
    visit_date TEXT NOT NULL
)
""")

rows = [
    (1, "Aarav Sharma", 34, "560001", "M", "Hypertension", "2026-10-01"),
    (2, "Diya Nair", 36, "560002", "F", "Type 2 Diabetes", "2026-10-02"),
    (3, "Rohan Verma", 32, "560001", "M", "Asthma", "2026-10-03"),
    (4, "Ananya Iyer", 45, "560034", "F", "Migraine", "2026-10-04"),
    (5, "Vikram Rao", 48, "560035", "M", "Hypertension", "2026-10-05"),
    (6, "Meera Joshi", 42, "560034", "F", "Thyroid Disorder", "2026-10-06"),
    (7, "Karthik Menon", 57, "560078", "M", "Coronary Artery Disease", "2026-10-07"),
    (8, "Priya Kulkarni", 54, "560079", "F", "Type 2 Diabetes", "2026-10-08"),
    (9, "Siddharth Das", 59, "560078", "M", "Hypertension", "2026-10-09"),
    (10, "Neha Gupta", 29, "560001", "F", "Asthma", "2026-10-10"),
]

cur.executemany(
    "INSERT INTO patients VALUES (?, ?, ?, ?, ?, ?, ?)",
    rows,
)
conn.commit()
conn.close()
print(f"Created {db_path} with {len(rows)} rows.")