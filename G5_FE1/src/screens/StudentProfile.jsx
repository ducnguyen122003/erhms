import {studentNameParts, studentProfileGroups} from './studentProfileFields';
import './student-profile.css';

export function StudentProfileHeader({record, badge}) {
 const name = record.fullName || record.name;
 const {familyName, givenName} = studentNameParts(record);
 const initials = [familyName, givenName].filter(Boolean).map(part => part[0].toUpperCase()).join('');
 return <section className="admin-card student-profile-header">
  <span className="student-profile-avatar" aria-hidden="true">{initials}</span>
  <div>
   <h2>{name}</h2>
   <p>{[record.studentCode, record.campus, record.major, record.cohort].filter(Boolean).join(' · ')}</p>
  </div>
  {badge}
 </section>;
}

export function StudentProfileSections({record}) {
 const values = {...record, ...studentNameParts(record)};
 return <div className="student-profile-sections">
  {studentProfileGroups.filter(group => !group.summary && (!group.optional || group.fields.some(field => values[field.key]))).map(group =>
   <section key={group.title} className="student-profile-section">
    <h2>{group.title}</h2>
    <dl>{group.fields.map(field => {
     const value = values[field.key];
     const content = field.type === 'date' && value ? value.split('-').reverse().join('/') : (value || '—');
     return <div key={field.key} className={field.type === 'textarea' ? 'screen-field-wide' : undefined}>
      <dt>{field.label}</dt><dd>{content}</dd>
     </div>;
    })}</dl>
   </section>
  )}
 </div>;
}
