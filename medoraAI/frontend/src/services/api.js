// API service for Medora AI backend
const BASE_URL = import.meta.env.VITE_API_BASE || 'http://localhost:8081';

// Ask a disease question via RAG
export async function askDiseaseQuestion(question) {
  const response = await fetch(`${BASE_URL}/api/rag/ask?question=${encodeURIComponent(question)}`);
  if (!response.ok) {
    throw new Error('Failed to get answer from RAG service');
  }
  return response.json();
}

// Submit feedback for a RAG answer
export async function submitFeedback(question, rating, comment) {
  const response = await fetch(`${BASE_URL}/api/feedback`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ question, rating, comment }),
  });
  if (!response.ok) {
    throw new Error('Failed to submit feedback');
  }
  return response.json();
}

// Get feedback summary
export async function getFeedbackSummary() {
  const response = await fetch(`${BASE_URL}/api/feedback/summary`);
  if (!response.ok) {
    throw new Error('Failed to get feedback summary');
  }
  return response.json();
}

// Chat with the appointment bot
export async function chatWithBot(sessionId, message) {
  const response = await fetch(`${BASE_URL}/api/appointment-chat/message`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ sessionId, message }),
  });
  if (!response.ok) {
    throw new Error('Failed to get response from chat bot');
  }
  return response.json();
}

// Get the LangGraph4j workflow graph as Mermaid diagram
export async function getWorkflowGraph() {
  const response = await fetch(`${BASE_URL}/api/appointment-chat/graph`);
  if (!response.ok) {
    throw new Error('Failed to fetch workflow graph');
  }
  return response.json();
}

// Simulate the workflow with step-by-step execution trace
export async function simulateWorkflow(message) {
  const response = await fetch(`${BASE_URL}/api/appointment-chat/simulate`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ message }),
  });
  if (!response.ok) {
    throw new Error('Failed to simulate workflow');
  }
  return response.json();
}

// Upload a bill (PDF or image) and get its details extracted by the local AI
export async function extractBill(file) {
  const form = new FormData();
  form.append('file', file);
  let response;
  try {
    response = await fetch(`${BASE_URL}/api/bills/extract`, { method: 'POST', body: form });
  } catch {
    throw new Error('Cannot reach the Medora AI backend. Make sure it is running on port 8081.');
  }
  if (!response.ok) {
    let message = `Could not read this bill (error ${response.status}).`;
    try {
      const body = await response.json();
      message = body.detail || body.message || message;
    } catch { /* keep default message */ }
    throw new Error(message);
  }
  return response.json();
}
