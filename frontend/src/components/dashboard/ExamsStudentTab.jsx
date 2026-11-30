import { useState, useEffect, useCallback } from 'react'
import { BookmarkSimple as BookMarked, CalendarBlank as CalendarDays, CaretDown as ChevronDown, CaretUp as ChevronUp } from '@phosphor-icons/react'
import api from '../../services/api'
import { PageTitle, EmptyState, Spinner } from './PortalUI'
import { Badge } from '../ui/badge'
import { uiImages } from '../../assets/uiImages'

function fmtDate(value) {
  if (!value) return '-'
  return new Date(value).toLocaleDateString('en-IN', { day: '2-digit', month: 'short', year: 'numeric' })
}

export function ExamsStudentTab({ showMsg }) {
  const [exams, setExams] = useState([])
  const [loading, setLoading] = useState(true)
  const [expandedId, setExpandedId] = useState(null)
  const [schedule, setSchedule] = useState([])
  const [loadingSchedule, setLoadingSchedule] = useState(false)

  const load = useCallback(async () => {
    setLoading(true)
    try {
      const examRes = await api.get('/api/student/exams')
      setExams(Array.isArray(examRes.data) ? examRes.data : [])
    } catch {
      showMsg?.('Failed to load examinations', 'error')
    } finally {
      setLoading(false)
    }
  }, [showMsg])

  useEffect(() => { load() }, [load])

  const toggleExam = async (exam) => {
    if (expandedId === exam.id) { setExpandedId(null); setSchedule([]); return }
    setExpandedId(exam.id)
    setLoadingSchedule(true)
    try {
      const res = await api.get(`/api/student/exams/${exam.id}/schedule`)
      setSchedule(Array.isArray(res.data) ? res.data : [])
    } catch {
      setSchedule([])
    } finally {
      setLoadingSchedule(false)
    }
  }

  if (loading) {
    return <div className="flex items-center justify-center py-20"><Spinner color="blue" /></div>
  }

  return (
    <div className="space-y-6">
      <PageTitle
        icon={BookMarked}
        title="Examinations"
        subtitle="Published exams and your paper schedules."
        accent="blue"
        image={uiImages.library} imageAlt="Students studying in the library"
      />

      {exams.length === 0 ? (
        <div className="glass-card p-12 border border-white/60">
          <EmptyState icon={CalendarDays} title="No published exams" accent="blue" description="Your exam schedule will appear here once the examination section publishes it." />
        </div>
      ) : (
        <div className="space-y-4">
          {exams.map(exam => {
            const expanded = expandedId === exam.id
            return (
              <div key={exam.id} className="glass-card overflow-hidden border border-white/60">
                <div className="flex flex-wrap items-center justify-between gap-3 px-5 py-4">
                  <button onClick={() => toggleExam(exam)} className="flex items-center gap-2 text-left">
                    {expanded ? <ChevronUp size={16} className="text-slate-400" /> : <ChevronDown size={16} className="text-slate-400" />}
                    <div>
                      <p className="font-semibold text-slate-800">{exam.name}</p>
                      <p className="text-xs text-slate-400">
                        {exam.semesterName} - {exam.examType?.replace('_', ' ')}
                        {' - '}{fmtDate(exam.startDate)} - {fmtDate(exam.endDate)}
                        {' - '}{exam.scheduleCount} paper{exam.scheduleCount === 1 ? '' : 's'}
                      </p>
                    </div>
                  </button>
                  <div className="flex items-center gap-3">
                    <Badge variant={exam.status === 'PUBLISHED' ? 'success' : 'secondary'}>{exam.status}</Badge>
                  </div>
                </div>

                {expanded && (
                  <div className="border-t border-white/50 bg-white/20">
                    {loadingSchedule ? (
                      <p className="px-5 py-4 text-xs text-slate-400">Loading schedule...</p>
                    ) : schedule.length === 0 ? (
                      <p className="px-5 py-4 text-xs text-slate-400">No papers are scheduled for your section.</p>
                    ) : (
                      <div className="overflow-x-auto">
                        <table className="collego-table">
                          <thead><tr><th>Course</th><th>Date</th><th>Time</th></tr></thead>
                          <tbody>
                            {schedule.map(s => (
                              <tr key={s.id}>
                                <td className="text-slate-700 font-medium">{s.courseName} <span className="text-slate-400 text-[10px]">{s.courseCode}</span></td>
                                <td className="text-slate-500">{fmtDate(s.examDate)}</td>
                                <td className="text-slate-500">{s.startTime?.slice(0, 5)} - {s.endTime?.slice(0, 5)}</td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    )}
                    <p className="px-5 py-3 text-[10px] text-slate-400">
                      Carry your college ID to every paper.
                    </p>
                  </div>
                )}
              </div>
            )
          })}
        </div>
      )}

    </div>
  )
}
