const average = values => values.length ? values.reduce((sum, value) => sum + Number(value), 0) / values.length : null;

/** Below this share of held sessions a learner's attendance is flagged for follow-up. */
export const LOW_ATTENDANCE = 80;

/** Class overview from the roster rows that ClassProgressDetail returns for the learner manager. */
export function rosterSummary(students = []) {
 const held = Math.max(0, ...students.map(student => student.finalizedSessions || 0));
 const planned = Math.max(0, ...students.map(student => student.totalSessions || 0));
 const rates = students.map(student => student.attendanceRate).filter(value => value != null);
 const totals = students.map(student => student.totalScore).filter(value => value != null);
 return {count: students.length, held, planned, rate: average(rates), total: average(totals), graded: totals.length};
}

/** Pass rule of the course: total at least 5 and final test above 4 (TrainingWorkflows.academicDetails). */
export function passes(student) {
 return student.totalScore != null && Number(student.totalScore) >= 5
  && student.finalTestScore != null && Number(student.finalTestScore) > 4;
}

export function lowAttendance(student) {
 return student.attendanceRate != null && Number(student.attendanceRate) < LOW_ATTENDANCE;
}
