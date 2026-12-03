package backup

import (
	"context"
	"database/sql"
	"os"
	"path/filepath"
	"testing"
	"time"

	"siplink/internal/store"
	"siplink/internal/testutil"
)

func TestBackupAndPrune(t *testing.T) {
	st := testutil.Store(t)
	ctx := context.Background()
	if err := st.CreateRegion(ctx, &store.Region{Name: "华东"}); err != nil {
		t.Fatal(err)
	}
	dir := filepath.Join(t.TempDir(), "backups")
	day := time.Date(2026, 11, 16, 3, 30, 0, 0, time.Local)
	name, err := Now(ctx, st.DB, dir, day)
	if err != nil || name != "siplink-2026-11-16.db" {
		t.Fatalf("%q %v", name, err)
	}
	second, err := Now(ctx, st.DB, dir, day.Add(time.Hour))
	if err != nil || second != "siplink-2026-11-16-043000.db" {
		t.Fatalf("%q %v", second, err)
	}
	info, _ := os.Stat(filepath.Join(dir, name))
	if info.Mode().Perm() != 0o600 {
		t.Errorf("mode %v", info.Mode())
	}
	// The copy is a working database with the data.
	db, err := sql.Open("sqlite", filepath.Join(dir, name))
	if err != nil {
		t.Fatal(err)
	}
	var n int
	if err := db.QueryRow(`SELECT count(*) FROM regions`).Scan(&n); err != nil || n != 1 {
		t.Errorf("regions in backup: %d %v", n, err)
	}
	db.Close()
	for i := 1; i <= 3; i++ {
		if _, err := Now(ctx, st.DB, dir, day.AddDate(0, 0, i)); err != nil {
			t.Fatal(err)
		}
		os.Chtimes(filepath.Join(dir, "siplink-"+day.AddDate(0, 0, i).Format("2006-01-02")+".db"), time.Now(), day.AddDate(0, 0, i))
	}
	os.Chtimes(filepath.Join(dir, name), time.Now(), day)
	os.Chtimes(filepath.Join(dir, second), time.Now(), day.Add(time.Hour))
	removed, err := Prune(dir, 3)
	if err != nil || len(removed) != 2 {
		t.Fatalf("pruned %v %v", removed, err)
	}
	list, _ := List(dir)
	if len(list) != 3 || list[0].Name != "siplink-2026-11-19.db" {
		t.Errorf("left: %+v", list)
	}
}

// bigStore is a database large enough that copying it takes a while (about 20 MB).
func bigStore(t *testing.T) *store.Store {
	t.Helper()
	st := testutil.Store(t)
	if _, err := st.DB.Exec(`CREATE TABLE filler(x BLOB)`); err != nil {
		t.Fatal(err)
	}
	for range 200 {
		if _, err := st.DB.Exec(`INSERT INTO filler VALUES(randomblob(100000))`); err != nil {
			t.Fatal(err)
		}
	}
	return st
}

// watch runs backup while it lists dir over and over; it returns the sizes the list
// showed for each name while backup ran, and what backup returned. started is called
// once, when the first file of any name appears in dir.
func watch(t *testing.T, dir string, backup func() error, started func()) (map[string][]int64, error) {
	t.Helper()
	seen := map[string][]int64{}
	done := make(chan error, 1)
	go func() { done <- backup() }()
	once := false
	for {
		select {
		case err := <-done:
			return seen, err
		default:
		}
		if entries, _ := os.ReadDir(dir); len(entries) > 0 && !once {
			once = true
			started()
		}
		list, _ := List(dir)
		for _, f := range list {
			seen[f.Name] = append(seen[f.Name], f.Size)
			if file, info, err := Open(dir, f.Name); err == nil {
				seen[f.Name] = append(seen[f.Name], info.Size)
				file.Close()
			}
		}
	}
}

// TestBackupListedOnlyComplete: while a backup is written, List and Open show nothing of
// it; once written, the whole file.
func TestBackupListedOnlyComplete(t *testing.T) {
	st := bigStore(t)
	dir := filepath.Join(t.TempDir(), "backups")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	seen, err := watch(t, dir, func() error { return To(context.Background(), st.DB, filepath.Join(dir, "siplink-2026-12-03.db")) }, func() {})
	if err != nil {
		t.Fatal(err)
	}
	info, err := os.Stat(filepath.Join(dir, "siplink-2026-12-03.db"))
	if err != nil {
		t.Fatal(err)
	}
	for name, sizes := range seen {
		for _, n := range sizes {
			if name != "siplink-2026-12-03.db" || n != info.Size() {
				t.Errorf("listed while written: %s of %d bytes (complete: %d)", name, n, info.Size())
				break
			}
		}
	}
	if list, _ := List(dir); len(list) != 1 || list[0].Size != info.Size() {
		t.Errorf("after: %+v", list)
	}
}

// TestBackupCancelledLeavesNothing: a backup cancelled while it is written leaves no file
// behind, neither listed nor under its name.
func TestBackupCancelledLeavesNothing(t *testing.T) {
	st := bigStore(t)
	dir := filepath.Join(t.TempDir(), "backups")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		t.Fatal(err)
	}
	ctx, cancel := context.WithCancel(context.Background())
	defer cancel()
	target := filepath.Join(dir, "siplink-2026-12-03.db")
	_, err := watch(t, dir, func() error { return To(ctx, st.DB, target) }, cancel)
	if err == nil {
		t.Fatal("the backup was not cancelled")
	}
	if list, _ := List(dir); len(list) != 0 {
		t.Errorf("listed after the cancel: %+v", list)
	}
	if entries, _ := os.ReadDir(dir); len(entries) != 0 {
		t.Errorf("left in the directory: %s", entries[0].Name())
	}
}

// TestCleanRemovesPartialCopies: what a backup stopped with its process left (the partial
// copy and the journal beside it) is removed; backups and other files stay.
func TestCleanRemovesPartialCopies(t *testing.T) {
	dir := t.TempDir()
	stale := []string{partial + "siplink-2026-12-01.db-123", partial + "siplink-2026-12-01.db-123-journal"}
	for _, name := range append([]string{"siplink-2026-11-30.db", "notes.txt"}, stale...) {
		if err := os.WriteFile(filepath.Join(dir, name), []byte("x"), 0o600); err != nil {
			t.Fatal(err)
		}
	}
	removed, err := Clean(dir)
	if err != nil || len(removed) != 2 {
		t.Fatalf("removed %v %v", removed, err)
	}
	entries, _ := os.ReadDir(dir)
	if len(entries) != 2 || entries[0].Name() != "notes.txt" || entries[1].Name() != "siplink-2026-11-30.db" {
		t.Errorf("left: %v", entries)
	}
	if removed, err := Clean(filepath.Join(dir, "missing")); err != nil || removed != nil {
		t.Errorf("missing directory: %v %v", removed, err)
	}
}

func TestNextRun(t *testing.T) {
	loc := time.FixedZone("CST", 8*3600)
	now := time.Date(2026, 11, 16, 2, 0, 0, 0, loc)
	if got := NextRun(now, "03:30"); !got.Equal(time.Date(2026, 11, 16, 3, 30, 0, 0, loc)) {
		t.Error(got)
	}
	if got := NextRun(now.Add(2*time.Hour), "03:30"); !got.Equal(time.Date(2026, 11, 17, 3, 30, 0, 0, loc)) {
		t.Error(got)
	}
}
