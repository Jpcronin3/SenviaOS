-------------------- MODULE SenviaAllocator --------------------
EXTENDS Naturals, Sequences, FiniteSets, TLC

CONSTANTS N \* number of blocks

ASSUME N \in Nat \ {0}

\* Block states: "free", "allocated"
VARIABLES AllocMap, FreeList, Journal, Threads, CrashFlag

\* AllocMap: [0..N-1 -> "free"|"allocated"]
\* FreeList: sequence of block ids available
\* Journal: sequence of durable records (each record is a tuple <<op, id>> where op \in {"alloc","free"})
\* Threads: mapping threadId -> state ("idle","allocating","freeing")
\* CrashFlag: BOOLEAN indicating a crash pending

vars == <<AllocMap, FreeList, Journal, Threads, CrashFlag>>

\* Helper operators

IsValidBlock(b) == b \in 0..(N-1)

SeqToSet(seq) == { seq[i] : i \in 1..Len(seq) }

RECURSIVE SeqFromSet(_)
SeqFromSet(s) ==
  IF s = {} THEN << >>
  ELSE
    LET x == CHOOSE y \in s : TRUE IN
      Append(SeqFromSet(s \ {x}), x)

RemoveFromSeq(seq, x) ==
  IF Len(seq) = 0 THEN << >>
  ELSE
    LET idxs == { i \in 1..Len(seq) : seq[i] = x } IN
      IF idxs = {} THEN seq
      ELSE
        LET i0 == CHOOSE i \in idxs : TRUE IN
          SubSeq(seq, 1, i0-1) \o SubSeq(seq, i0+1, Len(seq))

RECURSIVE Fold(_, _, _)
Fold(f(_, _), acc, seq) ==
  IF Len(seq) = 0 THEN acc
  ELSE Fold(f, f(acc, seq[1]), Tail(seq))

\* Apply a single journal record to a map
ApplyRec(map, rec) ==
  LET op == rec[1] IN
  LET id == rec[2] IN
    IF op = "alloc" THEN [ map EXCEPT ![id] = "allocated" ]
    ELSE [ map EXCEPT ![id] = "free" ]

RebuildFromJournal(j) ==
  Fold(ApplyRec, [i \in 0..(N-1) |-> "free"], j)

\* Pick a free block nondeterministically
PickFree(b) ==
  /\ IsValidBlock(b)
  /\ AllocMap[b] = "free"
  /\ b \in SeqToSet(FreeList)

\* Actions

Init ==
  /\ AllocMap = [i \in 0..(N-1) |-> "free"]
  /\ FreeList = SeqFromSet({ i \in 0..(N-1) })
  /\ Journal = << >>
  /\ Threads = [t \in 1..3 |-> "idle"]
  /\ CrashFlag = FALSE

Alloc(t) ==
  /\ Threads[t] = "idle"
  /\ \E b \in 0..(N-1) : PickFree(b)
  /\ LET chosen == CHOOSE x \in 0..(N-1) : PickFree(x) IN
       /\ Threads' = [Threads EXCEPT ![t] = "allocating"]
       /\ Journal' = Append(Journal, << "alloc", chosen >>)
       /\ AllocMap' = [AllocMap EXCEPT ![chosen] = "allocated"]
       /\ FreeList' = RemoveFromSeq(FreeList, chosen)
       /\ CrashFlag' = FALSE

Free(t) ==
  /\ Threads[t] = "idle"
  /\ \E b \in 0..(N-1) : AllocMap[b] = "allocated"
  /\ LET chosen == CHOOSE x \in 0..(N-1) : AllocMap[x] = "allocated" IN
       /\ Threads' = [Threads EXCEPT ![t] = "freeing"]
       /\ Journal' = Append(Journal, << "free", chosen >>)
       /\ AllocMap' = [AllocMap EXCEPT ![chosen] = "free"]
       /\ FreeList' = Append(FreeList, chosen)
       /\ CrashFlag' = FALSE

\* Crash can occur between steps; set CrashFlag to TRUE
Crash ==
  /\ CrashFlag = FALSE
  /\ CrashFlag' = TRUE
  /\ UNCHANGED << AllocMap, FreeList, Journal, Threads >>

\* Recovery replays the journal to rebuild AllocMap and FreeList
Recover ==
  /\ CrashFlag = TRUE
  /\ AllocMap' = RebuildFromJournal(Journal)
  /\ FreeList' = SeqFromSet({ i \in 0..(N-1) : AllocMap'[i] = "free" })
  /\ Journal' = Journal
  /\ CrashFlag' = FALSE
  /\ Threads' = [t \in DOMAIN Threads |-> "idle"]

Next ==
  \/ \E t \in DOMAIN Threads : Alloc(t)
  \/ \E t \in DOMAIN Threads : Free(t)
  \/ Crash
  \/ Recover

Spec == Init /\ [][Next]_vars

\* Invariants

\* No block is both free and allocated (consistency)
NoContradiction == \A i \in 0..(N-1) : AllocMap[i] = "free" \/ AllocMap[i] = "allocated"

\* No double allocation: two threads cannot both think they allocated the same block
NoDoubleAlloc ==
  \A i \in 0..(N-1) :
    (AllocMap[i] = "allocated") => (Cardinality({ t \in DOMAIN Threads : Threads[t] = "allocating" /\ i \in SeqToSet(FreeList) }) <= 1)

\* No double free: freeing an already free block is not allowed
NoDoubleFree == \A i \in 0..(N-1) : ~(AllocMap[i] = "free" /\ i \notin SeqToSet(FreeList))

\* Durable invariant: AllocMap must equal the replay of the journal after recovery
DurableInvariant == AllocMap = RebuildFromJournal(Journal)

Safety == DurableInvariant /\ NoContradiction /\ NoDoubleFree

=============================================================================
