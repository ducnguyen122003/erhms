import test from 'node:test';
import assert from 'node:assert/strict';
import {lowAttendance, passes, rosterSummary} from '../src/screens/classRosterSummary.js';

const learner = (values = {}) => ({totalSessions: 10, finalizedSessions: 4, attendedSessions: 4, attendanceRate: 100, ...values});

test('class overview averages only learners that have a rate or a published total', () => {
 const summary = rosterSummary([
  learner({attendanceRate: 100, totalScore: 7.1}),
  learner({attendanceRate: 50, totalScore: null}),
  learner({finalizedSessions: 0, attendedSessions: 0, attendanceRate: null, totalScore: 8.9})
 ]);
 assert.deepEqual(summary, {count: 3, held: 4, planned: 10, rate: 75, total: 8, graded: 2});
});

test('empty roster has no averages', () => {
 assert.deepEqual(rosterSummary([]), {count: 0, held: 0, planned: 0, rate: null, total: null, graded: 0});
});

test('passing needs a total of at least 5 and a final test above 4', () => {
 assert.equal(passes({totalScore: 5, finalTestScore: 4.5}), true);
 assert.equal(passes({totalScore: 7, finalTestScore: 4}), false);
 assert.equal(passes({totalScore: 4.99, finalTestScore: 9}), false);
 assert.equal(passes({totalScore: null, finalTestScore: 9}), false);
});

test('attendance below 80 percent of held sessions is flagged', () => {
 assert.equal(lowAttendance({attendanceRate: 79.99}), true);
 assert.equal(lowAttendance({attendanceRate: 80}), false);
 assert.equal(lowAttendance({attendanceRate: null}), false);
});
