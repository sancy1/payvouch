package core

import (
	"encoding/csv"
	"os"
	"path/filepath"
	"testing"
)

const root = "../../.."

func TestExecutionStatesMatchTheSpecification(t *testing.T) {
	file, err := os.Open(filepath.Join(root, "specification", "lifecycle-execution.csv"))
	if err != nil {
		t.Fatal(err)
	}
	defer file.Close()
	rows, err := csv.NewReader(file).ReadAll()
	if err != nil {
		t.Fatal(err)
	}
	spec := map[string]bool{}
	for _, row := range rows[1:] {
		spec[row[0]], spec[row[2]] = true, true
	}
	if len(spec) != len(ExecutionStates()) {
		t.Fatalf("specification has %d states, code has %d", len(spec), len(ExecutionStates()))
	}
	for _, state := range ExecutionStates() {
		if !spec[string(state)] {
			t.Errorf("state %s is not in the specification", state)
		}
	}
}

func TestSharedScenariosAreVisible(t *testing.T) {
	files, err := filepath.Glob(filepath.Join(root, "conformance", "scenarios", "C-*.yaml"))
	if err != nil {
		t.Fatal(err)
	}
	if len(files) != 16 {
		t.Fatalf("found %d scenarios, want 16", len(files))
	}
}
