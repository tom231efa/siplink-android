package web

import (
	"net/http"
	"net/http/httptest"
	"testing"

	"siplink/internal/provision"
	"siplink/internal/secret"
	"siplink/internal/store"
)

// TestDocumentNotOlderThanItsRevision: an enrollment or a sync reads the client first;
// when the administrator saves the client before the document is built, the old content
// is never remembered under the new revision, where every later sync would answer 204
// with it until the next edit. The edit reaches the phone.
func TestDocumentNotOlderThanItsRevision(t *testing.T) {
	h := newHarness(t)
	east := h.region("华东")
	f := h.fixture("标准", nil)
	root, _ := h.loggedIn("root", store.RoleSuper)
	ctx := t.Context()
	edit := func(id int64, name, user string) {
		form := f.form(name, east, user)
		form.Set("fwdBusySet", "1")
		form.Set("fwdBusy", "8000")
		created(t, root.post("/clients/"+itoa(id), form), "/clients/")
	}
	// race goes on with the client the request read before the edit, as the handler
	// does: build, bind when enrolling, remember. It returns what the phone got.
	race := func(stale *store.Client, bind func()) *provision.Document {
		b, err := h.srv.buildDocument(httptest.NewRequest("POST", "/", nil).WithContext(ctx), stale)
		if err != nil {
			t.Fatal(err)
		}
		if len(b.problems) > 0 {
			t.Fatalf("problems: %v", b.problems)
		}
		bind()
		rep, _ := h.st.ClientReport(ctx, stale.ID)
		if err := h.srv.remember(rep, b); err != nil {
			t.Fatal(err)
		}
		if err := h.st.SaveReport(ctx, rep); err != nil {
			t.Fatal(err)
		}
		return b.doc
	}
	check := func(path, key string, got *provision.Document) {
		t.Helper()
		code, body, _ := h.deviceCall("/api/device/v1/sync", key, got.Version)
		if code == http.StatusOK {
			got = decode(t, body)
		}
		if got.Settings.ForwardBusy != "8000" {
			t.Errorf("%s, then sync %d: the edit never reaches the phone", path, code)
		}
	}

	// Sync: the phone is bound; the request read its client by the device key.
	id, token := newClient(t, root, f, "前台", east, "1001")
	code, body, _ := h.deviceCall("/p/"+token, "", "")
	if code != http.StatusOK {
		t.Fatalf("enroll: %d", code)
	}
	key := decode(t, body).DeviceKey
	stale, err := h.st.ClientByDeviceKey(ctx, secret.HashHex(key))
	if err != nil {
		t.Fatal(err)
	}
	edit(id, "前台", "1001")
	check("sync", key, race(stale, func() {}))

	// Enrollment: the request read the pending client by its token.
	id, token = newClient(t, root, f, "后台", east, "1002")
	if stale, err = h.st.ClientByEnrollToken(ctx, secret.HashHex(token)); err != nil {
		t.Fatal(err)
	}
	edit(id, "后台", "1002")
	key = secret.Token(32)
	check("enrollment", key, race(stale, func() {
		if _, err := h.st.Enroll(ctx, secret.HashHex(token), secret.HashHex(key), "i"); err != nil {
			t.Fatal(err)
		}
	}))
}
