import React from 'react';
import { createRoot } from 'react-dom/client';
import App from './App.jsx';
import './styles.css';

// Note: StrictMode is intentionally not used. Its double-mounted effects would open two SSE
// connections and re-register the Monaco completion provider in development.
createRoot(document.getElementById('root')).render(<App />);
