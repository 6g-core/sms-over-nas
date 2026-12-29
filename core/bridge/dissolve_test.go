package main

import "testing"

func TestDissolveRequest(t *testing.T) {
	if _, ok := readDissolve([]byte(`{"uc":"UC1","id":"a1","op":"dissolve","gid":"group-0123456789abcdef0123456789abcdef","v":1}`)); !ok {
		t.Fatal("valid request")
	}
	for _, v := range []string{`{"uc":"UC1","id":"a1","op":"dissolve","gid":"group-0123456789abcdef0123456789abcdef"}`, `{"uc":"UC1","id":"a1","op":"dissolve","gid":"*","v":1}`} {
		if _, ok := readDissolve([]byte(v)); ok {
			t.Fatal("invalid request")
		}
	}
}
